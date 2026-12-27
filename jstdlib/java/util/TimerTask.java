package java.util;

import java.util.concurrent.atomic.AtomicReference;

/** A task for a {@link Timer}. It can be scheduled once, on one timer. */
public abstract class TimerTask implements Runnable {
    /** Null until the task is scheduled. */
    final AtomicReference<TimerQueue.Appointment> appointment = new AtomicReference<>();
    /** When the latest run was scheduled for; 0 before the first (TimerErrors). */
    volatile long scheduled;

    protected TimerTask() {
    }

    @Override
    public abstract void run();

    public boolean cancel() {
        TimerQueue.Appointment before = appointment.getAndSet(TimerQueue.Appointment.OVER);
        return before != null && before != TimerQueue.Appointment.OVER;
    }

    public long scheduledExecutionTime() {
        return scheduled;
    }
}
