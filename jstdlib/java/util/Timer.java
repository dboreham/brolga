package java.util;

import java.lang.ref.Reference;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs {@link TimerTask}s one after another on a thread of its own, in order of time. */
public class Timer {
    /** The number in the next default thread name. */
    private static final AtomicInteger unnamed = new AtomicInteger();

    private final TimerQueue queue;

    public Timer() {
        this(false);
    }

    public Timer(boolean isDaemon) {
        this(nextName(), isDaemon);
    }

    public Timer(String name) {
        this(name, false);
    }

    @SuppressWarnings("this-escape")
    public Timer(String name, boolean isDaemon) {
        Objects.requireNonNull(name, "name cannot be null");
        queue = new TimerQueue(this);
        Thread thread = new Thread(queue, name);
        // Always set: a new thread would otherwise take its maker's daemon status.
        thread.setDaemon(isDaemon);
        thread.start();
    }

    /** Counted from 0, over the timers that were given no name (TimerThread). */
    private static String nextName() {
        return "Timer-" + unnamed.getAndIncrement();
    }

    // The fences keep the timer reachable while its queue is in use, as through a slow
    // Date.getTime (TimerReach): its thread ends once the timer is dropped and the queue empty.
    public void schedule(TimerTask task, long delay) {
        try {
            checkDelay(delay);
            queue.add(task, after(delay), 0, false);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void schedule(TimerTask task, Date time) {
        try {
            queue.add(task, at(time), 0, false);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void schedule(TimerTask task, long delay, long period) {
        try {
            checkDelay(delay);
            checkPeriod(period);
            queue.add(task, after(delay), period, false);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void schedule(TimerTask task, Date firstTime, long period) {
        try {
            checkPeriod(period);
            queue.add(task, at(firstTime), period, false);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void scheduleAtFixedRate(TimerTask task, long delay, long period) {
        try {
            checkDelay(delay);
            checkPeriod(period);
            queue.add(task, after(delay), period, true);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void scheduleAtFixedRate(TimerTask task, Date firstTime, long period) {
        try {
            checkPeriod(period);
            queue.add(task, at(firstTime), period, true);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public void cancel() {
        try {
            queue.close();
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    public int purge() {
        try {
            return queue.purge();
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    private static void checkDelay(long delay) {
        if (delay < 0) {
            throw new IllegalArgumentException("Negative delay.");
        }
    }

    private static void checkPeriod(long period) {
        if (period <= 0) {
            throw new IllegalArgumentException("Non-positive period.");
        }
    }

    private static long after(long delay) {
        return checkTime(System.currentTimeMillis() + delay);
    }

    private static long at(Date time) {
        return checkTime(time.getTime());
    }

    private static long checkTime(long time) {
        if (time < 0) {
            throw new IllegalArgumentException("Illegal execution time.");
        }
        return time;
    }
}
