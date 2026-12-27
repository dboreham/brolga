import java.lang.ref.WeakReference;

/**
 * Frame objects held across task switches and collections, borrowed and kept by recursion, and
 * beside a weak reference, a scoped value and a failing cast.
 */
public class FrameBorrows {
    static final class Cell {
        int n;
        Cell(int n) { this.n = n; }
    }

    // Only the waiting thread makes one.
    static final class Held {
        int n;
        Held(int n) { this.n = n; }
    }

    static volatile boolean ready, done;
    static long checksum;
    static Cell kept;

    static void garbage() {
        for (int i = 0; i < 60; i++) {
            if (new int[100 + i].length == 0) {
                throw new AssertionError();
            }
        }
    }

    static int borrow(Cell c, int depth) {
        if (depth > 0) {
            return borrow(c, depth - 1);
        }
        garbage();
        Thread.yield();
        return c.n;
    }

    static int borrowHeld(Held h, int depth) {
        if (depth > 0) {
            return borrowHeld(h, depth - 1);
        }
        garbage();
        Thread.yield();
        return h.n;
    }

    static void worker() {
        Held h = new Held(1234);
        ready = true;
        while (!done) {
            garbage();
            Thread.yield();
        }
        checksum = borrowHeld(h, 8);
    }

    static Cell recursiveKeep(Cell c, int depth) {
        if (depth == 0) {
            kept = c;
            return c;
        }
        return recursiveKeep(c, depth - 1);
    }

    static int weak(Cell c) {
        WeakReference<Cell> w = new WeakReference<>(c);
        garbage();
        return w.get() == c ? c.n : -1;
    }

    static int scoped(Cell c) {
        ScopedValue<Cell> key = ScopedValue.newInstance();
        return ScopedValue.where(key, c).call(() -> key.get().n);
    }

    public static void main(String[] args) throws Exception {
        Thread t = new Thread(FrameBorrows::worker);
        t.start();
        while (!ready) {
            Thread.yield();
        }
        long sum = 0;
        Cell previous = new Cell(-1);
        for (int i = 0; i < 80; i++) {
            Cell next = new Cell(i);
            sum += previous.n + borrow(next, 3);
            previous = next;
            sum += borrow(new Cell(2 * i), 3);
        }
        sum += recursiveKeep(new Cell(789), 8).n;
        garbage();
        sum += kept.n;
        sum += weak(new Cell(99));
        sum += scoped(new Cell(77));
        Object bad = new Cell(8);
        try {
            String s = (String) bad;
            System.out.println(s);
        } catch (ClassCastException e) {
            System.out.println(e.getClass().getName());
        }
        done = true;
        t.join();
        System.out.println(sum + checksum + previous.n);
    }
}
