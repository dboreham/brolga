package java.util;

import java.lang.ref.WeakReference;

/** A {@link Timer}'s appointments and the body of its thread. */
final class TimerQueue implements Runnable {
    /** The longest wait: nothing wakes the thread when the program drops the timer. */
    private static final long LOOK_MILLIS = 500;

    /** One run of a task that is to come. */
    static final class Appointment {
        /** What a task refers to once it is over: cancelled, or its only run taken. */
        static final Appointment OVER = new Appointment(null, 0, 0, false, 0);

        private final TimerTask task;
        private final long due;
        private final long period;
        private final boolean fixedRate;
        /** Orders two appointments of the same time. */
        private final long number;

        private Appointment(TimerTask task, long due, long period, boolean fixedRate, long number) {
            this.task = task;
            this.due = due;
            this.period = period;
            this.fixedRate = fixedRate;
            this.number = number;
        }

        /** Whether the task still refers to this appointment. */
        private boolean stands() {
            return task.appointment.get() == this;
        }
    }

    private final PriorityQueue<Appointment> appointments = new PriorityQueue<>(
            Comparator.<Appointment>comparingLong(a -> a.due).thenComparingLong(a -> a.number));
    private final WeakReference<Timer> timer;
    private long made;
    private boolean closed;

    TimerQueue(Timer timer) {
        this.timer = new WeakReference<>(timer);
    }

    /** {@code period} is 0 for a task that runs once. */
    synchronized void add(TimerTask task, long due, long period, boolean fixedRate) {
        // A cancelled timer is reported before a null or used task (TimerErrors).
        if (closed) {
            throw new IllegalStateException("Timer already cancelled.");
        }
        Appointment first = new Appointment(task, due, period, fixedRate, made++);
        if (!task.appointment.compareAndSet(null, first)) {
            throw new IllegalStateException("Task already scheduled or cancelled");
        }
        appointments.add(first);
        notify();
    }

    synchronized void close() {
        closed = true;
        appointments.clear();
        notify();
    }

    synchronized int purge() {
        int before = appointments.size();
        appointments.removeIf(a -> !a.stands());
        return before - appointments.size();
    }

    @Override
    public void run() {
        try {
            while (runNext()) {
                // A task that is due again at once must not keep the other threads waiting.
                Thread.yield();
            }
        } finally {
            // Also when a task throws: the timer then refuses as a cancelled one (TimerThread).
            close();
        }
    }

    /** Runs one task; its frame is gone before the next wait, so a finished task can be freed. */
    private boolean runNext() {
        TimerTask task = take();
        if (task == null) {
            return false;
        }
        task.run();
        return true;
    }

    /** Waits for the next run; null when the thread is to end. */
    private synchronized TimerTask take() {
        while (!closed) {
            long now = System.currentTimeMillis();
            TimerTask task = claim(now);
            if (task != null) {
                return task;
            }
            if (timer.refersTo(null) && !outstanding()) {
                break;
            }
            try {
                wait(pause(now));
            } catch (InterruptedException e) {
                // An interrupt of a waiting timer is lost (TimerThread).
            }
        }
        return null;
    }

    /** Takes the first run that is due and not cancelled, and books the one after it. */
    private TimerTask claim(long now) {
        while (!appointments.isEmpty() && appointments.peek().due <= now) {
            Appointment taken = appointments.poll();
            // A late fixed-delay run counts as scheduled for now, any other for when it was due
            // (TimerTimes).
            long scheduled = taken.period == 0 || taken.fixedRate ? taken.due : now;
            Appointment next = Appointment.OVER;
            if (taken.period != 0) {
                long due = scheduled + taken.period;
                // Both terms are non-negative, so a negative sum has overflowed.
                next = new Appointment(taken.task, due < 0 ? Long.MAX_VALUE : due, taken.period,
                        taken.fixedRate, made++);
            }
            if (taken.task.appointment.compareAndSet(taken, next)) {
                if (next != Appointment.OVER) {
                    appointments.add(next);
                }
                taken.task.scheduled = scheduled;
                return taken.task;
            }
        }
        return null;
    }

    private boolean outstanding() {
        for (Appointment appointment : appointments) {
            if (appointment.stands()) {
                return true;
            }
        }
        return false;
    }

    /** How long to wait when nothing is due at {@code now}. */
    private long pause(long now) {
        return appointments.isEmpty()
                ? LOOK_MILLIS
                : Math.min(LOOK_MILLIS, appointments.peek().due - now);
    }
}
