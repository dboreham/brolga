/*
 *  Copyright 2014 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TThreadLocal to java.lang.ThreadLocal,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.util.Objects;
import java.util.function.Supplier;
import brolga.internal.ShutdownHooks;
import brolga.internal.Threads;

/**
 * A value for each thread.
 *
 * <p>A plain instance holds its own values, so they are collected with it. In a program without
 * threads there is one value and it sits in a field. Otherwise a one-entry cache answers the
 * thread that used the instance last, and a table keyed by thread id answers the rest. The table
 * drops the entries of ended threads when it fills, so a long-lived instance used by many
 * short-lived threads stays small.
 *
 * <p>An inheritable instance holds its values in the table too, also in a program without threads.
 * Each thread lists, weakly, the inheritable instances it has stored a value in, which is where a
 * new thread finds what to copy. So a dropped instance is collected with its values.
 */
public class ThreadLocal<T> extends Object {
    /** What a slot holds for a stored {@code null}. */
    private static final Object NULL = new Object();

    /**
     * In a program without threads, this instance's value for the running thread, valid while
     * {@link #cachedFor} names that thread. Only the shutdown hooks change the running thread
     * there, one after another, and a thread never runs again once the next has begun. So the
     * thread's number is how many hooks have started, and no earlier thread's value is needed
     * again, except as something for a new thread to inherit. In a program with threads it is
     * {@link #lastThread}'s value.
     */
    private T cached;

    /** The running thread's number plus one when {@link #cached} holds its value, else 0. */
    private int cachedFor;

    /** In a program with threads, the thread whose value {@link #cached} is, or null. */
    private Thread lastThread;

    /**
     * The values by thread: a key and its slot side by side, in a power of two of cells found by
     * thread id with linear probing. A key's slot is null after {@link #remove}. Null until the
     * first store, and always for a plain instance in a program without threads.
     */
    private Object[] table;

    /** How many cells of {@link #table} hold a key. */
    private int used;

    public ThreadLocal() {
        super();
    }

    protected T initialValue() {
        return null;
    }

    public T get() {
        if (!Threads.cooperative()) {
            int thread = ShutdownHooks.startedCount() + 1;
            if (cachedFor == thread) {
                return cached;
            }
            T found = inheritable() ? fetch(Thread.currentThread()) : initialValue();
            cached = found;
            cachedFor = thread;
            return found;
        }
        Thread current = Thread.currentThread();
        if (current == lastThread) {
            return cached;
        }
        return fetch(current);
    }

    /** The value of {@code current} from the table, else a new initial value, which it keeps. */
    private T fetch(Thread current) {
        Object slot = held(current);
        if (slot != null) {
            lastThread = current;
            T found = unwrap(slot);
            cached = found;
            return found;
        }
        T initial = initialValue();
        keep(current, initial);
        return initial;
    }

    public void set(T value) {
        if (!Threads.cooperative()) {
            if (inheritable()) {
                keep(Thread.currentThread(), value);
            }
            cached = value;
            cachedFor = ShutdownHooks.startedCount() + 1;
            return;
        }
        keep(Thread.currentThread(), value);
    }

    public void remove() {
        if (table != null) {
            int at = find(Thread.currentThread());
            if (at >= 0) {
                table[at + 1] = null;
            }
        }
        if (!Threads.cooperative()) {
            cached = null;
            cachedFor = 0;
            return;
        }
        if (Thread.currentThread() == lastThread) {
            lastThread = null;
            cached = null;
        }
    }

    /** Whether a new thread may copy this instance's value. */
    boolean inheritable() {
        return false;
    }

    /** Records that {@code thread} has a value here, before the table first gets its key. */
    void list(Thread thread) {
    }

    /** The slot for {@code value}. */
    static Object slot(Object value) {
        return value == null ? NULL : value;
    }

    /** The value {@code slot} holds. */
    @SuppressWarnings("unchecked")
    static <S> S unwrap(Object slot) {
        return slot == NULL ? null : (S) slot;
    }

    /**
     * The cell in {@link #table} that holds {@code thread}'s key, or -1. The load factor stays
     * under one, so a probe reaches an empty cell.
     */
    private int find(Thread thread) {
        Object[] cells = table;
        if (cells == null) {
            return -1;
        }
        int mask = cells.length / 2 - 1;
        int cell = (int) thread.threadId() & mask;
        while (true) {
            Object key = cells[2 * cell];
            if (key == thread) {
                return 2 * cell;
            }
            if (key == null) {
                return -1;
            }
            cell = (cell + 1) & mask;
        }
    }

    /** The slot {@code thread} holds in the table, or null when it holds no value. */
    Object held(Thread thread) {
        int at = find(thread);
        return at < 0 ? null : table[at + 1];
    }

    /** Stores {@code value} for {@code thread} in the table and makes it the cached one. */
    private void keep(Thread thread, T value) {
        int at = find(thread);
        if (at < 0) {
            grow();
            list(thread);
            at = add(thread);
        }
        table[at + 1] = slot(value);
        lastThread = thread;
        cached = value;
    }

    /** Stores the slot a new thread inherited, which the thread has listed already. */
    void adopt(Thread thread, Object slot) {
        grow();
        int at = add(thread);
        table[at + 1] = slot;
    }

    /**
     * Makes room for one more key. A full table is rebuilt, without the entries of ended threads
     * and, for a plain instance, of removed values.
     */
    private void grow() {
        if (table == null || (used + 1) * 4 > table.length / 2 * 3) {
            rebuild();
        }
    }

    /** Adds the key {@code thread}, which the table lacks and has room for, and returns its index. */
    private int add(Thread thread) {
        Object[] cells = table;
        int mask = cells.length / 2 - 1;
        int cell = (int) thread.threadId() & mask;
        while (cells[2 * cell] != null) {
            cell = (cell + 1) & mask;
        }
        cells[2 * cell] = thread;
        used++;
        return 2 * cell;
    }

    /** Whether a rebuild keeps the entry at {@code i}; an inheritable key stays listed once. */
    private boolean live(Object[] cells, int i) {
        return cells[i] != null && (cells[i + 1] != null || inheritable())
                && ((Thread) cells[i]).isAlive();
    }

    /** Moves the live entries into a table at most half full once the next key is added. */
    private void rebuild() {
        Object[] old = table;
        int live = 0;
        if (old != null) {
            for (int i = 0; i < old.length; i += 2) {
                if (live(old, i)) {
                    live++;
                }
            }
        }
        int cells = 4;
        while (cells < (live + 1) * 2) {
            cells *= 2;
        }
        Object[] fresh = new Object[2 * cells];
        int mask = cells - 1;
        int kept = 0;
        if (old != null) {
            for (int i = 0; i < old.length; i += 2) {
                if (live(old, i)) {
                    int cell = (int) ((Thread) old[i]).threadId() & mask;
                    while (fresh[2 * cell] != null) {
                        cell = (cell + 1) & mask;
                    }
                    fresh[2 * cell] = old[i];
                    fresh[2 * cell + 1] = old[i + 1];
                    kept++;
                }
            }
        }
        table = fresh;
        used = kept;
    }

    public static <S> ThreadLocal<S> withInitial(Supplier<? extends S> supplier) {
        Objects.requireNonNull(supplier);
        return new ThreadLocal<>() {
            @Override
            protected S initialValue() {
                return supplier.get();
            }
        };
    }

    /**
     * The inheritable instances a thread lists. {@link InheritableThreadLocal} has the only
     * implementation, so a program without it links none of this, nor any weak reference.
     */
    abstract static class Inheritance {
        /** What a thread made by {@code parent}, whose list this is, starts with, or null. */
        abstract Inheritance child(Thread parent);

        /** Gives the instances the values {@code thread} inherited, on its first run. */
        abstract void start(Thread thread);
    }
}
