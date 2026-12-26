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
 * <p>An inheritable instance keeps its values in an array on each thread, which a new thread
 * copies, at the index the instance takes when it first stores, and answers the thread that used
 * it last from the same cache. A stored {@code null} is a marker, so a value never set or removed
 * and a stored {@code null} stay apart. Indices are never reused, because nothing tells the
 * library that an instance is gone, so an inheritable instance's values stay until its thread ends.
 */
public class ThreadLocal<T> extends Object {
    /** What a slot holds for a stored {@code null}. */
    private static final Object NULL = new Object();

    private static int nextIndex;

    /** The index in each thread's array, taken on the first inheritable store; -1 before. */
    private int index = -1;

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
     * In a program with threads, the plain values by thread: a key and its slot side by side, in
     * a power of two of cells found by thread id with linear probing. A key's slot is null after
     * {@link #remove}. Null until the first store.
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
            T found = inheritable() ? lookUp(Thread.currentThread()) : initialValue();
            cached = found;
            cachedFor = thread;
            return found;
        }
        Thread current = Thread.currentThread();
        if (current == lastThread) {
            return cached;
        }
        return inheritable() ? lookUp(current) : fetch(current);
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

    private T lookUp(Thread current) {
        Object[] values = current.locals;
        if (values != null && index >= 0 && index < values.length) {
            Object slot = values[index];
            if (slot != null) {
                T found = value(slot);
                if (Threads.cooperative()) {
                    lastThread = current;
                    cached = found;
                }
                return found;
            }
        }
        T initial = initialValue();
        store(current, initial);
        return initial;
    }

    public void set(T value) {
        if (!Threads.cooperative()) {
            if (inheritable()) {
                store(Thread.currentThread(), value);
            }
            cached = value;
            cachedFor = ShutdownHooks.startedCount() + 1;
            return;
        }
        Thread current = Thread.currentThread();
        if (inheritable()) {
            store(current, value);
        } else {
            keep(current, value);
        }
    }

    public void remove() {
        if (index >= 0) {
            Object[] values = Thread.currentThread().locals;
            if (values != null && index < values.length) {
                values[index] = null;
            }
        }
        if (!Threads.cooperative()) {
            cached = null;
            cachedFor = 0;
            return;
        }
        Thread current = Thread.currentThread();
        int at = find(current);
        if (at >= 0) {
            table[at + 1] = null;
        }
        if (current == lastThread) {
            lastThread = null;
            cached = null;
        }
    }

    /** Whether a new thread may copy this instance's value, which the thread's array lets it do. */
    boolean inheritable() {
        return false;
    }

    /** What {@code slot} holds as a value of this instance. */
    @SuppressWarnings("unchecked")
    T value(Object slot) {
        return slot == NULL ? null : (T) slot;
    }

    /** The slot for {@code value}. */
    Object slot(T value) {
        return value == null ? NULL : value;
    }

    @SuppressWarnings("unchecked")
    private static <S> S unwrap(Object slot) {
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
    private Object held(Thread thread) {
        int at = find(thread);
        return at < 0 ? null : table[at + 1];
    }

    /**
     * Stores {@code value} for {@code thread} in the table and makes it the cached one. A full
     * table is rebuilt first, without the entries of ended threads and removed values.
     */
    private void keep(Thread thread, T value) {
        int at = find(thread);
        if (at < 0) {
            if (table == null || (used + 1) * 4 > table.length / 2 * 3) {
                rebuild();
            }
            Object[] cells = table;
            int mask = cells.length / 2 - 1;
            int cell = (int) thread.threadId() & mask;
            while (cells[2 * cell] != null) {
                cell = (cell + 1) & mask;
            }
            cells[2 * cell] = thread;
            used++;
            at = 2 * cell;
        }
        table[at + 1] = value == null ? NULL : value;
        lastThread = thread;
        cached = value;
    }

    /** Moves the live entries into a table at most half full once the next key is added. */
    private void rebuild() {
        Object[] old = table;
        int live = 0;
        if (old != null) {
            for (int i = 0; i < old.length; i += 2) {
                if (old[i] != null && old[i + 1] != null && ((Thread) old[i]).isAlive()) {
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
                if (old[i] != null && old[i + 1] != null && ((Thread) old[i]).isAlive()) {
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

    /**
     * Stores {@code value} for {@code thread} in its array. It reads the array again, because an
     * {@link #initialValue} that ran first may have grown it.
     */
    private void store(Thread thread, T value) {
        if (index < 0) {
            index = nextIndex++;
        }
        Object[] values = thread.locals;
        if (values == null || index >= values.length) {
            int length = values == null ? 8 : values.length;
            while (length <= index) {
                length *= 2;
            }
            Object[] grown = new Object[length];
            if (values != null) {
                System.arraycopy(values, 0, grown, 0, values.length);
            }
            thread.locals = grown;
            values = grown;
        }
        values[index] = slot(value);
        if (Threads.cooperative()) {
            lastThread = thread;
            cached = value;
        }
    }

    /**
     * The values a new thread starts with: the inheritable ones of {@code parent}, each through
     * its {@code childValue}.
     */
    static Object[] inherited(Object[] parent) {
        Object[] child = parent.clone();
        for (int i = 0; i < child.length; i++) {
            if (child[i] != null) {
                child[i] = ((InheritableThreadLocal.Inherited<?>) child[i]).child();
            }
        }
        return child;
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
}
