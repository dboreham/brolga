package java.util.concurrent;

import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Predicate;
import brolga.internal.OneThreadWaits;
import brolga.internal.Threads;

/**
 * The elements of a blocking queue or deque with a capacity, and the threads that wait to add to
 * it or to take from it. {@link ArrayBlockingQueue}, {@link LinkedBlockingQueue} and
 * {@link LinkedBlockingDeque} each hold one; a {@link SynchronousQueue} holds one of capacity
 * zero.
 *
 * <p><b>Waiting.</b> Threads switch only where one waits. A thread that finds no room, or no
 * element, joins a first-come line and parks with the queue as its blocker. It is never woken to
 * try again: the thread that makes room puts the first waiting adder's element in and readies
 * it, and the thread that adds an element hands it to the first waiting taker and readies it,
 * each in the same step as its own change. So waiters are served in the order they came, a thread
 * that arrives later cannot take what a waiter was woken for, and a waiter that leaves on a
 * time-out or an interrupt has nothing to pass on. A waiter that was served returns what it was
 * served, also when its time ran out or an interrupt arrived before it ran, whether before or
 * after it was served; the interrupt stays set. Hence two rules hold whenever a thread can run:
 * takers wait only while there is no element, and adders wait only while there is no room. No
 * room is ever kept for an element that is not in the queue.
 *
 * <p>In a program that can start no thread nothing else can serve a waiter: an untimed wait ends
 * the program with the deadlock report, and a timed one sleeps for its time.
 *
 * <p><b>Calls into the program.</b> Nothing else here can switch threads, so each method runs
 * whole except where it calls code of the program: an element's {@code equals} or
 * {@code toString}, a predicate, a consumer, or a collection given as an argument. Such code may
 * change this queue, wait and so let another thread change it, or throw. Before every such call
 * the fields describe exactly the elements held, and nothing read before the call is trusted
 * after it except numbers:
 *
 * <p>Each element has a number, and the numbers rise from the first element to the last. A number
 * is never used twice. A walk remembers the number it stands on and goes on at the nearest
 * element beyond it, so it passes every element that was there throughout exactly once. A search
 * or a bulk method ends at the last number there was when it began, so a callback that adds on
 * every call cannot keep it going; an iterator and a spliterator go on to whatever end the queue
 * has when they reach it. A removal that follows a callback looks its element up by number and
 * does nothing if it has gone.
 *
 * <p>The elements are in a ring of two arrays, which grows up to the capacity. No element is null.
 */
final class BlockingElements<E> {
    static final int CHARACTERISTICS = Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.CONCURRENT;

    /** A parked thread, with the element it wants to add or the one it was handed. */
    private static final class Waiter<E> {
        final Thread thread;
        final boolean atFront;
        E item;
        /** Set by the thread that added this waiter's element or handed it one. */
        boolean served;
        Waiter<E> prev;
        Waiter<E> next;

        Waiter(Thread thread, E item, boolean atFront) {
            this.thread = thread;
            this.item = item;
            this.atFront = atFront;
        }
    }

    /** Waiters, first come first. */
    private static final class Line<E> {
        Waiter<E> first;
        Waiter<E> last;

        void add(Waiter<E> waiter) {
            waiter.prev = last;
            if (last == null) {
                first = waiter;
            } else {
                last.next = waiter;
            }
            last = waiter;
        }

        void remove(Waiter<E> waiter) {
            if (waiter.prev == null) {
                first = waiter.next;
            } else {
                waiter.prev.next = waiter.next;
            }
            if (waiter.next == null) {
                last = waiter.prev;
            } else {
                waiter.next.prev = waiter.prev;
            }
            waiter.prev = null;
            waiter.next = null;
        }

        int size() {
            int size = 0;
            for (Waiter<E> waiter = first; waiter != null; waiter = waiter.next) {
                size++;
            }
            return size;
        }
    }

    /** The queue these are the elements of: the blocker of its waiters, and never drained into. */
    private final Object owner;
    private final int capacity;
    private Object[] items = new Object[0];
    private long[] numbers = new long[0];
    /** The index of the first element in the two arrays. */
    private int head;
    private int count;
    /** The number of the next element added in front, and of the next one added at the end. */
    private long front;
    private long back = 1;
    private final Line<E> takers = new Line<>();
    private final Line<E> adders = new Line<>();

    BlockingElements(Object owner, int capacity) {
        this.owner = owner;
        this.capacity = capacity;
    }

    // The ring. Nothing in this part calls out or waits.

    private int slot(int position) {
        int toEnd = items.length - head;
        return position >= toEnd ? position - toEnd : head + position;
    }

    @SuppressWarnings("unchecked")
    private E itemAt(int position) {
        return (E) items[slot(position)];
    }

    private long numberAt(int position) {
        return numbers[slot(position)];
    }

    /** Makes the arrays longer when they are full; the caller has checked the capacity. */
    private void makeRoom() {
        int length = items.length;
        if (count < length) {
            return;
        }
        int grown = Math.min(capacity, grown(length));
        Object[] newItems = new Object[grown];
        long[] newNumbers = new long[grown];
        int tail = length - head;
        System.arraycopy(items, head, newItems, 0, tail);
        System.arraycopy(items, 0, newItems, tail, head);
        System.arraycopy(numbers, head, newNumbers, 0, tail);
        System.arraycopy(numbers, 0, newNumbers, tail, head);
        items = newItems;
        numbers = newNumbers;
        head = 0;
    }

    /** A length to grow an array of this length to: twice it, or the longest there is. */
    private static int grown(int length) {
        if (length == Integer.MAX_VALUE) {
            throw new OutOfMemoryError();
        }
        return length < 8 ? 16 : length < 1 << 30 ? length << 1 : Integer.MAX_VALUE;
    }

    private void insertFirst(E e) {
        makeRoom();
        head = head == 0 ? items.length - 1 : head - 1;
        items[head] = e;
        numbers[head] = front--;
        count++;
    }

    private void insertLast(E e) {
        makeRoom();
        int i = slot(count);
        items[i] = e;
        numbers[i] = back++;
        count++;
    }

    /** Puts an element in at a position, under a number that keeps the numbers rising. */
    private void insertAt(int position, E e, long number) {
        makeRoom();
        if (position < count - position) {
            head = head == 0 ? items.length - 1 : head - 1;
            for (int p = 0; p < position; p++) {
                int to = slot(p);
                int from = slot(p + 1);
                items[to] = items[from];
                numbers[to] = numbers[from];
            }
        } else {
            for (int p = count; p > position; p--) {
                int to = slot(p);
                int from = slot(p - 1);
                items[to] = items[from];
                numbers[to] = numbers[from];
            }
        }
        int i = slot(position);
        items[i] = e;
        numbers[i] = number;
        count++;
    }

    /** Copies the element and its number at one position to another. */
    private void move(int from, int to) {
        int source = slot(from);
        int target = slot(to);
        items[target] = items[source];
        numbers[target] = numbers[source];
    }

    /** Takes out the element at a position, moving the fewer of its neighbours. */
    private E removeAt(int position) {
        E e = itemAt(position);
        // The gap walks to the nearer end, one neighbour at a time.
        int step = position < count / 2 ? -1 : 1;
        int end = step < 0 ? 0 : count - 1;
        for (int p = position; p != end; p += step) {
            move(p + step, p);
        }
        items[slot(end)] = null;
        if (step < 0) {
            head = slot(1);
        }
        count--;
        return e;
    }

    /**
     * The position of the first element numbered above {@code number}, or the count when there is
     * none. {@code hint} is tried first.
     */
    private int above(long number, int hint) {
        if (hint >= 0 && hint <= count && (hint == 0 || numberAt(hint - 1) <= number)
                && (hint == count || numberAt(hint) > number)) {
            return hint;
        }
        int low = 0;
        int high = count;
        while (low < high) {
            int middle = low + ((high - low) >>> 1);
            if (numberAt(middle) > number) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return low;
    }

    /**
     * The position of the last element numbered below {@code number}, or -1 when there is none.
     * {@code hint} is tried first.
     */
    private int below(long number, int hint) {
        if (hint >= -1 && hint < count && (hint == -1 || numberAt(hint) < number)
                && (hint == count - 1 || numberAt(hint + 1) >= number)) {
            return hint;
        }
        int low = -1;
        int high = count - 1;
        while (low < high) {
            int middle = high - ((high - low) >>> 1);
            if (numberAt(middle) < number) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /** The position of the element with this number, or -1 when it has gone. */
    private int find(long number) {
        int position = below(number, -2) + 1;
        return position < count && numberAt(position) == number ? position : -1;
    }

    // Adding, taking and the waiters. Only a park switches threads here.

    /** Readies a waiter whose element is now in, or who now has one. */
    private void serve(Line<E> line, Waiter<E> waiter) {
        line.remove(waiter);
        waiter.served = true;
        LockSupport.unpark(waiter.thread);
    }

    /** Hands the element to the first waiting taker, or adds it if there is room. */
    private boolean insert(E e, boolean atFront) {
        if (Threads.cooperative()) {
            Waiter<E> taker = takers.first;
            if (taker != null) {
                taker.item = e;
                serve(takers, taker);
                return true;
            }
        }
        if (count == capacity) {
            return false;
        }
        if (atFront) {
            insertFirst(e);
        } else {
            insertLast(e);
        }
        return true;
    }

    /** Adds the elements of the first waiting adders while there is room. */
    private void admit() {
        while (count < capacity) {
            Waiter<E> adder = adders.first;
            if (adder == null) {
                return;
            }
            if (adder.atFront) {
                insertFirst(adder.item);
            } else {
                insertLast(adder.item);
            }
            serve(adders, adder);
        }
    }

    /** Takes out the element at a position and lets a waiting adder use the room. */
    private E release(int position) {
        E e = removeAt(position);
        if (Threads.cooperative()) {
            admit();
        }
        return e;
    }

    /**
     * Takes the first or the last element. With no capacity there is none to take, and the
     * element of the first waiting adder is taken straight from it.
     */
    private E extract(boolean atFront) {
        if (count > 0) {
            return release(atFront ? 0 : count - 1);
        }
        if (Threads.cooperative()) {
            Waiter<E> adder = adders.first;
            if (adder != null && capacity == 0) {
                E e = adder.item;
                serve(adders, adder);
                return e;
            }
        }
        return null;
    }

    /**
     * Parks in a line until served; false when {@code nanos} pass first, if {@code timed}. A
     * waiter that leaves unserved for any reason is out of the line before this returns.
     */
    private boolean awaitService(Line<E> line, Waiter<E> waiter, boolean timed, long nanos)
            throws InterruptedException {
        line.add(waiter);
        try {
            long end = timed ? System.nanoTime() + nanos : 0;
            while (!waiter.served) {
                if (timed) {
                    long left = end - System.nanoTime();
                    if (left <= 0) {
                        return false;
                    }
                    LockSupport.parkNanos(owner, left);
                } else if (Threads.commonPool()) {
                    Completions.park(owner, 0);
                } else {
                    LockSupport.park(owner);
                }
                if (!waiter.served && Thread.interrupted()) {
                    throw new InterruptedException();
                }
            }
            return true;
        } finally {
            if (!waiter.served) {
                line.remove(waiter);
            }
        }
    }

    boolean offer(E e, boolean atFront) {
        return insert(Objects.requireNonNull(e), atFront);
    }

    void add(E e, boolean atFront, String full) {
        if (!insert(Objects.requireNonNull(e), atFront)) {
            throw new IllegalStateException(full);
        }
    }

    /**
     * Adds, waiting for room. {@code interruptFirst} says whether an interrupt that is already set
     * throws when there is room.
     */
    void put(E e, boolean atFront, boolean interruptFirst) throws InterruptedException {
        Objects.requireNonNull(e);
        if (interruptFirst && Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (insert(e, atFront)) {
            return;
        }
        if (Threads.cooperative()) {
            awaitService(adders, new Waiter<>(Thread.currentThread(), e, atFront), false, 0);
            return;
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        throw OneThreadWaits.deadlock();
    }

    boolean offerWithin(E e, boolean atFront, long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(e);
        long nanos = unit.toNanos(timeout);
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (insert(e, atFront)) {
            return true;
        }
        if (nanos <= 0) {
            return false;
        }
        if (Threads.cooperative()) {
            return awaitService(adders, new Waiter<>(Thread.currentThread(), e, atFront), true, nanos);
        }
        OneThreadWaits.pause(nanos);
        return insert(e, atFront);
    }

    E poll(boolean atFront) {
        return extract(atFront);
    }

    /** Takes, waiting for an element; {@code interruptFirst} as for {@link #put}. */
    E take(boolean atFront, boolean interruptFirst) throws InterruptedException {
        if (interruptFirst && Thread.interrupted()) {
            throw new InterruptedException();
        }
        E e = extract(atFront);
        if (e != null) {
            return e;
        }
        if (Threads.cooperative()) {
            Waiter<E> waiter = new Waiter<>(Thread.currentThread(), null, atFront);
            awaitService(takers, waiter, false, 0);
            return waiter.item;
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        throw OneThreadWaits.deadlock();
    }

    E pollWithin(boolean atFront, long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        E e = extract(atFront);
        if (e != null || nanos <= 0) {
            return e;
        }
        if (Threads.cooperative()) {
            Waiter<E> waiter = new Waiter<>(Thread.currentThread(), null, atFront);
            return awaitService(takers, waiter, true, nanos) ? waiter.item : null;
        }
        OneThreadWaits.pause(nanos);
        return extract(atFront);
    }

    E peek(boolean atFront) {
        return count == 0 ? null : itemAt(atFront ? 0 : count - 1);
    }

    /** The element, or NoSuchElementException for the null an empty queue gave. */
    static <E> E present(E e) {
        if (e == null) {
            throw new NoSuchElementException();
        }
        return e;
    }

    int size() {
        return count;
    }

    int remainingCapacity() {
        return capacity - count;
    }

    void clear() {
        for (int p = 0; p < count; p++) {
            items[slot(p)] = null;
        }
        head = 0;
        count = 0;
        if (Threads.cooperative()) {
            admit();
        }
    }

    // The methods that call code of the program.

    /** Adds each element at the end until one does not fit; a constructor's collection. */
    void fill(Collection<? extends E> c) {
        for (E e : c) {
            if (!insert(Objects.requireNonNull(e), false)) {
                throw new IllegalArgumentException();
            }
        }
    }

    /**
     * Adds the collection's elements at the end. They are all read first, so a collection that
     * throws or holds a null adds nothing; then each is added, and the first that does not fit
     * throws, with those before it added.
     */
    boolean addAll(Collection<? extends E> c, String full) {
        if (c == owner) {
            throw new IllegalArgumentException();
        }
        Object[] gathered = new Object[8];
        int n = 0;
        for (E e : c) {
            Objects.requireNonNull(e);
            if (n == gathered.length) {
                gathered = Arrays.copyOf(gathered, grown(n));
            }
            gathered[n++] = e;
        }
        for (int i = 0; i < n; i++) {
            @SuppressWarnings("unchecked")
            E e = (E) gathered[i];
            add(e, false, full);
        }
        return n > 0;
    }

    boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        long at = front;
        long end = back;
        int position = 0;
        while (true) {
            position = above(at, position);
            if (position == count) {
                return false;
            }
            at = numberAt(position);
            if (at >= end) {
                return false;
            }
            if (o.equals(itemAt(position++))) {
                return true;
            }
        }
    }

    /**
     * Removes the first element equal to the object, or the last one when not forward. An
     * element that went while it was being compared is not there to remove, so the search goes
     * on past it.
     */
    boolean remove(Object o, boolean forward) {
        if (o == null) {
            return false;
        }
        long low = front;
        long high = back;
        long at = forward ? low : high;
        int position = forward ? 0 : count - 1;
        while (true) {
            position = forward ? above(at, position) : below(at, position);
            if (position < 0 || position == count) {
                return false;
            }
            at = numberAt(position);
            if (at >= high || at <= low) {
                return false;
            }
            boolean equal = o.equals(itemAt(position));
            position += forward ? 1 : -1;
            if (equal) {
                int found = find(at);
                if (found >= 0) {
                    release(found);
                    return true;
                }
            }
        }
    }

    /**
     * Removes the elements the predicate accepts, all together once it has seen every element:
     * a predicate that throws removes nothing, and one that changes the queue is not undone.
     */
    boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        long[] chosen = new long[8];
        int n = 0;
        long at = front;
        long end = back;
        int position = 0;
        while (true) {
            position = above(at, position);
            if (position == count) {
                break;
            }
            at = numberAt(position);
            if (at >= end) {
                break;
            }
            if (filter.test(itemAt(position++))) {
                if (n == chosen.length) {
                    chosen = Arrays.copyOf(chosen, grown(n));
                }
                chosen[n++] = at;
            }
        }
        return n > 0 && removeNumbered(chosen, n);
    }

    /** Removes the elements that still have one of these rising numbers. */
    private boolean removeNumbered(long[] chosen, int n) {
        int kept = 0;
        int next = 0;
        for (int p = 0; p < count; p++) {
            // Both lists rise, so one pass over each finds the chosen.
            long number = numberAt(p);
            while (next < n && chosen[next] < number) {
                next++;
            }
            if (next == n || chosen[next] != number) {
                if (kept != p) {
                    move(p, kept);
                }
                kept++;
            }
        }
        if (kept == count) {
            return false;
        }
        for (int p = kept; p < count; p++) {
            items[slot(p)] = null;
        }
        count = kept;
        if (Threads.cooperative()) {
            admit();
        }
        return true;
    }

    boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> c.contains(e));
    }

    boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> !c.contains(e));
    }

    void forEach(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        long at = front;
        long end = back;
        int position = 0;
        while (true) {
            position = above(at, position);
            if (position == count) {
                return;
            }
            at = numberAt(position);
            if (at >= end) {
                return;
            }
            action.accept(itemAt(position++));
        }
    }

    /**
     * Moves up to {@code max} of the elements there are now into the collection, from the first.
     * They all leave the queue in one step, waiting adders are let in after them, and only then
     * is the collection called, once for each. So while the collection adds, the queue holds
     * what it says it holds and keeps no room back, and no other thread can take an element
     * that is on its way. If the collection throws, the element it threw on and those not yet
     * added go back under the numbers they had, each to a waiting taker or to the place its
     * number gives it, so an iterator that had passed one does not meet it again; one for which
     * there is no room any more is in neither collection. With no capacity the elements come
     * from the adders waiting now, and one the collection throws on is in neither, as its adder
     * has gone.
     */
    int drainTo(Collection<? super E> c, int max) {
        Objects.requireNonNull(c);
        if (c == owner) {
            throw new IllegalArgumentException();
        }
        if (max <= 0) {
            return 0;
        }
        int moved = 0;
        if (capacity == 0) {
            int waiting = 0;
            if (Threads.cooperative()) {
                waiting = adders.size();
            }
            for (int n = Math.min(max, waiting); moved < n; moved++) {
                E e = extract(true);
                if (e == null) {
                    break;
                }
                c.add(e);
            }
            return moved;
        }
        int n = Math.min(max, count);
        if (n == 0) {
            return 0;
        }
        Object[] out = new Object[n];
        long[] outNumbers = new long[n];
        for (int i = 0; i < n; i++) {
            int from = slot(i);
            out[i] = items[from];
            outNumbers[i] = numbers[from];
            items[from] = null;
        }
        head = slot(n);
        count -= n;
        if (Threads.cooperative()) {
            admit();
        }
        try {
            while (moved < n) {
                @SuppressWarnings("unchecked")
                E e = (E) out[moved];
                c.add(e);
                moved++;
            }
        } finally {
            for (int i = moved; i < n; i++) {
                @SuppressWarnings("unchecked")
                E e = (E) out[i];
                giveBack(e, outNumbers[i]);
            }
        }
        return moved;
    }

    /**
     * Returns an element a {@code drainTo} could not move: to the first waiting taker, or to the
     * place its number gives it if there is room.
     */
    private void giveBack(E e, long number) {
        if (Threads.cooperative()) {
            Waiter<E> taker = takers.first;
            if (taker != null) {
                taker.item = e;
                serve(takers, taker);
                return;
            }
        }
        if (count < capacity) {
            insertAt(above(number, -1), e, number);
        }
    }

    Object[] toArray() {
        Object[] a = new Object[count];
        copyInto(a);
        return a;
    }

    /** Storing an element may throw ArrayStoreException; the queue is not being changed then. */
    <T> T[] toArray(T[] a) {
        int size = count;
        T[] result = a.length >= size ? a : Arrays.copyOf(a, size);
        copyInto(result);
        if (result.length > size) {
            result[size] = null;
        }
        return result;
    }

    private void copyInto(Object[] a) {
        int tail = Math.min(count, items.length - head);
        System.arraycopy(items, head, a, 0, tail);
        System.arraycopy(items, 0, a, tail, count - tail);
    }

    /** The text of the elements there are now; an element's own text may change the queue. */
    String describe() {
        Object[] a = toArray();
        if (a.length == 0) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i] == owner ? "(this Collection)" : String.valueOf(a[i]));
        }
        return sb.append(']').toString();
    }

    Iterator<E> iterator(boolean forward) {
        return new Walk(forward);
    }

    Spliterator<E> spliterator() {
        return new Split<>(this);
    }

    /**
     * An iterator that holds the element it gives next, so a true {@code hasNext} is always
     * followed by an element, also when that element has been removed in between. It goes on from
     * the number of that element and so reflects later changes beyond it.
     */
    private final class Walk implements Iterator<E> {
        private final boolean forward;
        private E next;
        private long nextNumber;
        /** Where the element after the next one is expected. */
        private int hint;
        /** The number of the element given last, while {@code removable}. */
        private long given;
        private boolean removable;

        Walk(boolean forward) {
            this.forward = forward;
            hint = forward ? 0 : count - 1;
            fetch(forward ? Long.MIN_VALUE : Long.MAX_VALUE);
        }

        private void fetch(long from) {
            int position = forward ? above(from, hint) : below(from, hint);
            if (position < 0 || position == count) {
                next = null;
                return;
            }
            next = itemAt(position);
            nextNumber = numberAt(position);
            hint = forward ? position + 1 : position - 1;
        }

        @Override
        public boolean hasNext() {
            return next != null;
        }

        @Override
        public E next() {
            E e = next;
            if (e == null) {
                throw new NoSuchElementException();
            }
            given = nextNumber;
            removable = true;
            fetch(nextNumber);
            return e;
        }

        /** Removes the element given last, unless it has gone already. */
        @Override
        public void remove() {
            if (!removable) {
                throw new IllegalStateException();
            }
            removable = false;
            int position = find(given);
            if (position >= 0) {
                release(position);
            }
        }
    }

    /**
     * A spliterator that binds to the queue at its first use and then follows it as an iterator
     * does. A split hands out some of the next elements as an array of their own.
     */
    private static final class Split<E> implements Spliterator<E> {
        private final BlockingElements<E> elements;
        /** The number of the element handed out last. */
        private long at = Long.MIN_VALUE;
        private int hint;
        private boolean exhausted;

        Split(BlockingElements<E> elements) {
            this.elements = elements;
        }

        /** The next element, or null at the end; nothing is called between finding and stepping. */
        private E advance() {
            if (exhausted) {
                return null;
            }
            int position = elements.above(at, hint);
            if (position == elements.count) {
                exhausted = true;
                return null;
            }
            at = elements.numberAt(position);
            hint = position + 1;
            return elements.itemAt(position);
        }

        @Override
        public boolean tryAdvance(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            E e = advance();
            if (e == null) {
                return false;
            }
            action.accept(e);
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            for (E e = advance(); e != null; e = advance()) {
                action.accept(e);
            }
        }

        /**
         * Hands out the first half of the elements that are left, rounded down, so at least one
         * stays here: an ordered spliterator splits off a strict prefix. The JVM's sizes differ
         * from queue to queue (tests/probes/rewrite/SplitSizesProbe.java).
         */
        @Override
        public Spliterator<E> trySplit() {
            int half = (int) (estimateSize() / 2);
            if (half == 0) {
                return null;
            }
            Object[] prefix = new Object[half];
            for (int i = 0; i < half; i++) {
                prefix[i] = advance();
            }
            return Spliterators.spliterator(prefix, CHARACTERISTICS);
        }

        @Override
        public long estimateSize() {
            return exhausted ? 0 : elements.count - elements.above(at, hint);
        }

        @Override
        public int characteristics() {
            return CHARACTERISTICS;
        }
    }
}
