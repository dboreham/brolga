/*
 *  Copyright 2015 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TInheritableThreadLocal to java.lang.InheritableThreadLocal,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.ref.WeakReference;

/**
 * A thread local whose values a new thread copies from the thread that constructs it, through
 * {@link #childValue}, unless a builder turns inheritance off.
 */
public class InheritableThreadLocal<T> extends ThreadLocal<T> {
    /** The one reference every thread lists this instance by, made on the first store. */
    private WeakReference<InheritableThreadLocal<?>> self;

    public InheritableThreadLocal() {
    }

    protected T childValue(T parentValue) {
        return parentValue;
    }

    @Override
    boolean inheritable() {
        return true;
    }

    @Override
    void list(Thread thread) {
        if (self == null) {
            self = new WeakReference<>(this);
        }
        if (thread.inheritance == null) {
            thread.inheritance = new Listed();
        }
        ((Listed) thread.inheritance).add(self);
    }

    /** The slot a new thread gets for a parent's {@code slot}. */
    private Object childSlot(Object slot) {
        return slot(childValue(unwrap(slot)));
    }

    /**
     * A thread's list, in the order it first stored in each instance. An inherited value waits
     * here, and not in its instance, until the new thread runs: one that never does is then
     * collected with its values, which a long-lived instance would otherwise keep.
     */
    private static final class Listed extends ThreadLocal.Inheritance {
        private static final int SMALLEST = 4;

        private WeakReference<InheritableThreadLocal<?>>[] refs = array(SMALLEST);
        private int size;
        /** The slot inherited for each of {@link #refs}, or null once the thread has run. */
        private Object[] waiting;

        @SuppressWarnings("unchecked")
        private static WeakReference<InheritableThreadLocal<?>>[] array(int length) {
            return (WeakReference<InheritableThreadLocal<?>>[]) new WeakReference<?>[length];
        }

        void add(WeakReference<InheritableThreadLocal<?>> ref) {
            if (size == refs.length) {
                resize();
            }
            refs[size++] = ref;
        }

        /** Drops the collected instances, leaving the list at most half full. */
        private void resize() {
            int live = 0;
            for (int i = 0; i < size; i++) {
                if (!refs[i].refersTo(null)) {
                    live++;
                }
            }
            WeakReference<InheritableThreadLocal<?>>[] kept = array(Math.max(SMALLEST, 2 * live));
            int next = 0;
            // A collection during the allocation can only lower the number that are left.
            for (int i = 0; i < size; i++) {
                if (!refs[i].refersTo(null)) {
                    kept[next++] = refs[i];
                }
            }
            refs = kept;
            size = next;
        }

        /**
         * Reads each value just before its {@code childValue}, as the probe in fixture
         * InheritOrder shows: one an earlier call changed or removed is seen that way.
         */
        @Override
        ThreadLocal.Inheritance child(Thread parent) {
            // A childValue that stores elsewhere changes the list, so this walks a copy.
            WeakReference<InheritableThreadLocal<?>>[] listed = array(size);
            System.arraycopy(refs, 0, listed, 0, listed.length);
            Listed child = null;
            for (int i = 0; i < listed.length; i++) {
                InheritableThreadLocal<?> local = listed[i].get();
                if (local == null) {
                    continue;
                }
                Object slot = local.held(parent);
                if (slot == null) {
                    continue;
                }
                Object inherited = local.childSlot(slot);
                if (child == null) {
                    child = new Listed();
                    child.refs = array(Math.max(SMALLEST, listed.length));
                    child.waiting = new Object[listed.length];
                }
                child.refs[child.size] = listed[i];
                child.waiting[child.size] = inherited;
                child.size++;
            }
            return child;
        }

        @Override
        void start(Thread thread) {
            Object[] slots = waiting;
            if (slots == null) {
                return;
            }
            waiting = null;
            for (int i = 0; i < size; i++) {
                InheritableThreadLocal<?> local = refs[i].get();
                if (local != null) {
                    local.adopt(thread, slots[i]);
                }
            }
        }
    }
}
