import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Objects that a call only reads may live in the frame; every way of keeping one is here. */
public class FrameObjects {
    record Pos(int x, int y, int z) {}

    static final class Key {
        final long v;
        Key(long v) { this.v = v; }
        @Override public int hashCode() { return (int) v; }
        @Override public boolean equals(Object o) {
            // Collects while the object that is compared is in the caller's frame.
            if (v % 97 == 0) {
                garbage();
            }
            return o instanceof Key && ((Key) o).v == v;
        }
    }

    static final class Cell {
        int n;
        Cell(int n) { this.n = n; }
    }

    interface Sink {
        int take(Cell c);
    }

    static final class Reads implements Sink {
        public int take(Cell c) { return c.n; }
    }

    static final class Keeps implements Sink {
        Cell last;
        public int take(Cell c) { last = c; return c.n + 1; }
    }

    static final class Holder {
        Cell cell;
    }

    static final class Carrier extends RuntimeException {
        final transient Cell cell;
        Carrier(Cell cell) { this.cell = cell; }
    }

    static Cell stored;
    static final Cell[] array = new Cell[1];
    static final Holder holder = new Holder();
    static final ThreadLocal<Cell> local = new ThreadLocal<>();

    static void garbage() {
        for (int i = 0; i < 50; i++) {
            if (new int[64 + i].length == 0) {
                throw new AssertionError();
            }
        }
    }

    static int read(Cell c) {
        garbage();
        return c.n;
    }

    // Recursive, so the summary depends on itself.
    static int countdown(Cell c, int depth) {
        return depth == 0 ? c.n : countdown(c, depth - 1);
    }

    static Cell last;

    static int keepsAtTheEnd(Cell c, int depth) {
        if (depth == 0) {
            last = c;
            return c.n;
        }
        return keepsAtTheEnd(c, depth - 1);
    }

    static int nested(int depth) {
        if (depth == 0) {
            return 0;
        }
        Cell c = new Cell(depth);
        int below = nested(depth - 1);
        return below + read(c);
    }

    static Cell same(Cell c) { return c; }

    static void toStatic(Cell c) { stored = c; }
    static void toArray(Cell c) { array[0] = c; }
    static void toField(Cell c) { holder.cell = c; }
    static void toThrown(Cell c) { throw new Carrier(c); }
    static void toThreadLocal(Cell c) { local.set(c); }

    static int locked(Cell c) {
        synchronized (c) {
            return c.n;
        }
    }

    static int hashed(Cell c) {
        int first = System.identityHashCode(c);
        garbage();
        return first == System.identityHashCode(c) ? c.n : -1;
    }

    static boolean identical(Object a, Object b) { return a == b; }

    public static void main(String[] args) {
        lookups();
        identity();
        borrowed();
        kept();
        loopCarried();
        joined();
        System.out.println("nested " + nested(200));
    }

    static void lookups() {
        Map<Long, String> longs = new HashMap<>();
        Map<Integer, String> ints = new HashMap<>();
        Map<Pos, Integer> positions = new HashMap<>();
        Map<Key, Integer> keys = new HashMap<>();
        for (int i = -200; i < 600; i++) {
            longs.put((long) i, "l" + i);
            ints.put(i, "i" + i);
            positions.put(new Pos(i, -i, i * 3), i);
            keys.put(new Key(i), i);
        }
        long sum = 0;
        for (int round = 0; round < 3; round++) {
            for (int i = -250; i < 650; i++) {
                String a = longs.get((long) i);
                String b = ints.get(i);
                sum += a == null ? 1 : a.length();
                sum += b == null ? 1 : b.length();
                sum += positions.getOrDefault(new Pos(i, -i, i * 3), 7);
                sum += keys.containsKey(new Key(i)) ? i : 0;
                sum += longs.containsKey((long) i + 1) ? 1 : 0;
            }
        }
        garbage();
        System.out.println("lookups " + sum + " " + longs.get(599L) + " " + ints.get(-200)
                + " " + positions.get(new Pos(5, -5, 15)));
    }

    static void identity() {
        for (long v : new long[] {-129, -128, 127, 128}) {
            Long a = v;
            Long b = v;
            System.out.println(v + " " + (a == b) + " " + identical(a, b) + " " + identical(a, a)
                    + " " + a.equals(b));
        }
        Cell c = new Cell(1);
        Cell d = new Cell(1);
        System.out.println("cells " + identical(c, d) + " " + identical(c, c) + " "
                + (c.getClass() == d.getClass()) + " " + Objects.equals(c, d));
    }

    static void borrowed() {
        long sum = 0;
        Sink sink = new Reads();
        for (int i = 0; i < 1000; i++) {
            Cell c = new Cell(i);
            sum += read(c) + countdown(c, 5) + sink.take(c);
        }
        System.out.println("borrowed " + sum);
    }

    static void kept() {
        List<Cell> list = new ArrayList<>();
        Sink[] sinks = {new Reads(), new Keeps()};
        int sum = 0;
        for (int i = 1; i <= 20; i++) {
            Cell a = new Cell(i);
            toStatic(a);
            Cell b = new Cell(i + 100);
            toArray(b);
            Cell c = new Cell(i + 200);
            toField(c);
            Cell d = new Cell(i + 300);
            try {
                toThrown(d);
            } catch (Carrier e) {
                garbage();
                sum += e.cell.n;
            }
            Cell e = new Cell(i + 400);
            toThreadLocal(e);
            Cell f = new Cell(i + 500);
            list.add(same(f));
            Cell g = new Cell(i + 600);
            sum += locked(g) + hashed(new Cell(i + 700));
            Cell h = new Cell(i + 800);
            Sink sink = sinks[i & 1];
            sum += sink.take(h);
            Cell k = new Cell(i + 900);
            sum += keepsAtTheEnd(k, 3);
            garbage();
            sum += stored.n + array[0].n + holder.cell.n + local.get().n + list.get(i - 1).n
                    + last.n;
        }
        System.out.println("kept " + sum + " " + ((Keeps) sinks[1]).last.n);
    }

    static void loopCarried() {
        Cell previous = new Cell(-1);
        long sum = 0;
        for (int i = 0; i < 200; i++) {
            Cell c = new Cell(i);
            sum += previous.n * 1000 + read(c);
            sum += identical(previous, c) ? 1_000_000 : 0;
            previous = c;
        }
        Long before = null;
        for (long v = 0; v < 2000; v += 7) {
            Long now = v;
            if (before != null) {
                sum += now - before;
            }
            before = now;
        }
        System.out.println("loop " + sum + " " + previous.n + " " + before);
    }

    static void joined() {
        Cell shared = new Cell(5);
        stored = shared;
        long sum = 0;
        for (int i = 0; i < 500; i++) {
            Cell c = (i & 1) == 0 ? new Cell(i) : shared;
            sum += read(c);
        }
        System.out.println("joined " + sum);
    }
}
