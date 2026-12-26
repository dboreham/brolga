import java.lang.foreign.*;
import java.nio.ByteOrder;
import static java.lang.foreign.ValueLayout.*;
import static java.lang.foreign.MemoryLayout.PathElement.*;

// Arenas and scopes: closing, cleanup actions, slices, reinterpret, equality and threads.
public class ForeignLifetime {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + mask(String.valueOf(action.run())));
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + mask(String.valueOf(e.getMessage())));
            for (Throwable s : e.getSuppressed()) {
                System.out.println("    suppressed " + s.getClass().getName() + ": " + s.getMessage());
            }
        }
    }

    /** Addresses differ from run to run. Small ones, such as 0x0, do not. */
    static String mask(String s) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (true) {
            int hex = s.indexOf("0x", at);
            if (hex < 0) {
                return out.append(s.substring(at)).toString();
            }
            int end = hex + 2;
            while (end < s.length() && Character.digit(s.charAt(end), 16) >= 0) {
                end++;
            }
            out.append(s, at, hex).append(end - hex - 2 < 6 ? s.substring(hex, end) : "0xA");
            at = end;
        }
    }

    /** Whether two segments are equal, and whether their hash codes are. */
    static String alike(MemorySegment x, MemorySegment y) {
        return x.equals(y) + "/" + (x.hashCode() == y.hashCode());
    }

    static void v(String name, Runnable r) {
        t(name, () -> { r.run(); return "ok"; });
    }

    static void other(Runnable r) {
        Thread th = new Thread(r);
        th.start();
        try { th.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
    }

    public static void main(String[] args) throws Throwable {
        lifetime();
        cleanups();
        nested();
        slices();
        equality();
        threads();
    }

    static void lifetime() {
        Arena a = Arena.ofConfined();
        Arena b = Arena.ofShared();
        MemorySegment s = a.allocate(8);
        t("reinterpret same scope", () -> s.reinterpret(4).scope().equals(s.scope()));
        t("reinterpret bigger", () -> s.reinterpret(100).byteSize());
        t("reinterpret -1", () -> s.reinterpret(-1));
        t("reinterpret max", () -> s.reinterpret(Long.MAX_VALUE).byteSize());
        t("reinterpret -1 arena", () -> s.reinterpret(-1, b, null));
        t("reinterpret to b", () -> s.reinterpret(4, b, null).scope().equals(b.scope()));
        t("reinterpret to b keeps size", () -> s.reinterpret(b, null).byteSize());
        t("reinterpret global", () -> s.reinterpret(Arena.global(), null).scope().equals(Arena.global().scope()));
        t("reinterpret global cleanup", () -> s.reinterpret(Arena.global(), x -> {}).byteSize());
        t("reinterpret ro", () -> s.asReadOnly().reinterpret(4).isReadOnly());
        t("reinterpret ro arena", () -> s.asReadOnly().reinterpret(4, b, null).isReadOnly());
        t("reinterpret null arena", () -> s.reinterpret((Arena) null, null));
        v("reinterpret keeps a open", () -> {
            var moved = s.reinterpret(b, null);
            moved.set(JAVA_INT, 0, 5);
        });
        other(() -> {
            t("thread reinterpret", () -> s.reinterpret(4).byteSize());
            t("thread reinterpret into confined", () -> s.reinterpret(4, a, null).byteSize());
            t("thread reinterpret into shared", () -> s.reinterpret(4, b, null).byteSize());
        });
        MemorySegment inB = s.reinterpret(b, null);
        a.close();
        t("closed source reinterpret", () -> s.reinterpret(4).byteSize());
        t("closed source reinterpret alive", () -> s.reinterpret(4).scope().isAlive());
        t("closed source reinterpret to b", () -> s.reinterpret(4, b, null).byteSize());
        t("reinterpret into closed", () -> inB.reinterpret(4, a, null));
        t("reinterpret -1 into closed", () -> inB.reinterpret(-1, a, null));
        t("moved alive", () -> inB.scope().isAlive());
        b.close();
        t("moved closed", () -> inB.get(JAVA_INT, 0));
    }

    static void cleanups() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(8);
        s.set(JAVA_INT, 0, 42);
        MemorySegment[] leaked = new MemorySegment[1];
        s.reinterpret(a, x -> System.out.println("cleanup 1"));
        MemorySegment r = s.reinterpret(a, x -> {
            leaked[0] = x;
            System.out.println("cleanup 2 size " + x.byteSize() + " global " + x.scope().equals(Arena.global().scope())
                    + " same " + x.equals(s) + " ro " + x.isReadOnly() + " alive " + a.scope().isAlive());
            t("  in cleanup access orig", () -> s.get(JAVA_INT, 0));
            t("  in cleanup alloc", () -> a.allocate(8));
            v("  in cleanup close", () -> a.close());
            t("  in cleanup reinterpret", () -> x.reinterpret(a, null));
            t("  in cleanup reinterpret cleanup", () -> x.reinterpret(a, y -> System.out.println("late")));
        });
        s.asReadOnly().reinterpret(4, a, x -> System.out.println("cleanup 3 size " + x.byteSize() + " ro " + x.isReadOnly()));
        v("close with cleanups", () -> a.close());
        t("after close r", () -> r.get(JAVA_INT, 0));
        t("alive", () -> a.scope().isAlive());

        Arena b = Arena.ofShared();
        MemorySegment bs = b.allocate(8);
        bs.reinterpret(b, x -> System.out.println("b first"));
        bs.reinterpret(b, x -> { throw new IllegalArgumentException("boom 2"); });
        bs.reinterpret(b, x -> System.out.println("b middle"));
        bs.reinterpret(b, x -> { throw new UnsupportedOperationException("boom 4"); });
        bs.reinterpret(b, x -> System.out.println("b last"));
        v("close throwing", () -> b.close());
        t("alive", () -> b.scope().isAlive());
        v("close again", () -> b.close());

        Arena c = Arena.ofConfined();
        MemorySegment cs = c.allocate(8);
        cs.reinterpret(c, x -> System.out.println("c first"));
        cs.reinterpret(c, x -> { throw new AssertionError("err"); });
        v("close error", () -> c.close());
        t("alive", () -> c.scope().isAlive());

        Arena d = Arena.ofConfined();
        MemorySegment ds = d.allocate(8);
        RuntimeException same = new RuntimeException("same");
        ds.reinterpret(d, x -> { throw same; });
        ds.reinterpret(d, x -> { throw same; });
        v("close same twice", () -> d.close());

        Arena e = Arena.ofConfined();
        MemorySegment es = e.allocate(8);
        es.reinterpret(e, x -> { throw new Error("first run"); });
        es.reinterpret(e, x -> { throw new RuntimeException("x"); });
        v("close mixed", () -> e.close());
    }


    static void nested() {
        Arena outer = Arena.ofConfined();
        Arena inner = Arena.ofConfined();
        outer.allocate(1).reinterpret(outer, x -> inner.close());
        v("close closes another", () -> outer.close());
        t("other alive", () -> inner.scope().isAlive());
        t("scope is no arena", () -> (Object) inner.scope() instanceof Arena);
        for (int i = 0; i < 1000; i++) {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment s = a.allocate(4096);
                for (int j = 0; j < 20; j++) {
                    a.allocate(j);
                }
                s.set(JAVA_INT, 0, i);
                if (s.get(JAVA_INT, 4) != 0) {
                    throw new AssertionError("a block that was used before");
                }
            }
        }
    }

    static void slices() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(16, 16);
        t("slice 4", () -> s.asSlice(4).byteSize());
        t("slice 16", () -> s.asSlice(16).byteSize());
        t("slice 17", () -> s.asSlice(17));
        t("slice -1", () -> s.asSlice(-1));
        t("slice 4,12", () -> s.asSlice(4, 12).byteSize());
        t("slice 4,13", () -> s.asSlice(4, 13));
        t("slice 4,-1", () -> s.asSlice(4, -1));
        t("slice -1,1", () -> s.asSlice(-1, 1));
        t("slice 16,0", () -> s.asSlice(16, 0).byteSize());
        t("slice 17,0", () -> s.asSlice(17, 0));
        t("slice max,max", () -> s.asSlice(Long.MAX_VALUE, Long.MAX_VALUE));
        t("slice 1,max", () -> s.asSlice(1, Long.MAX_VALUE));
        t("slice 4,4,4", () -> s.asSlice(4, 4, 4).byteSize());
        t("slice 4,4,8", () -> s.asSlice(4, 4, 8));
        t("slice 4,4,3", () -> s.asSlice(4, 4, 3));
        t("slice 4,4,0", () -> s.asSlice(4, 4, 0));
        t("slice 4,4,-4", () -> s.asSlice(4, 4, -4));
        t("slice 4,40,3", () -> s.asSlice(4, 40, 3));
        t("slice 4,40,8", () -> s.asSlice(4, 40, 8));
        t("slice layout", () -> s.asSlice(4, JAVA_INT).byteSize());
        t("slice layout misaligned", () -> s.asSlice(2, JAVA_INT));
        t("slice layout oob", () -> s.asSlice(16, JAVA_INT));
        t("slice null layout", () -> s.asSlice(16, (MemoryLayout) null));
        t("slice of slice misaligned", () -> s.asSlice(2).get(JAVA_INT, 0));
        t("slice of slice aligned", () -> s.asSlice(2).get(JAVA_INT, 2));
        t("slice toString", () -> s.asSlice(2, 4).toString());
        t("slice ro", () -> s.asReadOnly().asSlice(2, 4).isReadOnly());
        t("maxalign none", () -> s.asSlice(1).byteSize());
        a.close();
    }

    static void equality() {
        Arena a = Arena.ofConfined();
        Arena b = Arena.ofConfined();
        MemorySegment s = a.allocate(8);
        t("self", () -> s.equals(s));
        t("slice0", () -> s.equals(s.asSlice(0, 4)));
        t("slice4", () -> s.equals(s.asSlice(4)));
        t("ro", () -> s.equals(s.asReadOnly()));
        t("other arena", () -> s.equals(s.reinterpret(b, null)));
        t("hash slice", () -> s.hashCode() == s.asSlice(0, 4).hashCode());
        t("alike empty slice", () -> alike(s, s.asSlice(0, 0)));
        t("alike ro", () -> alike(s, s.asReadOnly()));
        t("alike other arena", () -> alike(s, s.reinterpret(b, null)));
        t("alike ofAddress", () -> alike(s, MemorySegment.ofAddress(s.address())));
        t("alike read back", () -> {
            MemorySegment holder = a.allocate(ADDRESS);
            holder.set(ADDRESS, 0, s);
            return alike(s, holder.get(ADDRESS, 0));
        });
        t("map by address", () -> {
            var map = new java.util.HashMap<MemorySegment, Integer>();
            for (int i = 0; i < 1000; i++) {
                map.put(MemorySegment.ofAddress(16L * i), i);
            }
            int found = 0;
            for (int i = 0; i < 1000; i++) {
                if (map.get(MemorySegment.ofAddress(16L * i).reinterpret(16)) == i) {
                    found++;
                }
            }
            return found + " of " + map.size();
        });
        t("hash kept", () -> {
            Arena c = Arena.ofConfined();
            MemorySegment gone = c.allocate(8);
            int before = gone.hashCode();
            boolean[] elsewhere = new boolean[1];
            other(() -> elsewhere[0] = gone.hashCode() == before);
            c.close();
            return elsewhere[0] + " " + (gone.hashCode() == before);
        });
        t("null eq", () -> s.equals(null));
        t("str eq", () -> s.equals("x"));
        t("NULL hash", () -> alike(MemorySegment.NULL, MemorySegment.ofAddress(0))
                + " " + alike(MemorySegment.NULL, MemorySegment.NULL.reinterpret(8).asReadOnly()));
        t("fixed address", () -> {
            MemorySegment p = a.allocate(8, 8);
            StringBuilder out = new StringBuilder();
            for (long address : new long[] {1, 100, 1L << 32, (1L << 40) + 5, -8}) {
                p.set(JAVA_LONG, 0, address);
                MemorySegment read = p.get(ADDRESS, 0);
                out.append(alike(read, MemorySegment.ofAddress(address))).append(' ')
                        .append(alike(read, MemorySegment.ofAddress(address).reinterpret(16, b, null))).append(' ')
                        .append(read).append(';');
            }
            return out.toString();
        });
        t("NULL addr", () -> MemorySegment.NULL.address());
        t("NULL size", () -> MemorySegment.NULL.byteSize());
        t("NULL ro", () -> MemorySegment.NULL.isReadOnly());
        t("NULL native", () -> MemorySegment.NULL.isNative());
        t("NULL global", () -> MemorySegment.NULL.scope().equals(Arena.global().scope()));
        t("NULL toString", () -> MemorySegment.NULL.toString());
        t("NULL reinterpret", () -> MemorySegment.NULL.reinterpret(8).byteSize());
        t("NULL slice", () -> MemorySegment.NULL.asSlice(0).byteSize());
        t("NULL string", () -> MemorySegment.NULL.getString(0));
        t("scope same", () -> s.scope().equals(a.scope()));
        t("scope two segs", () -> s.scope().equals(a.allocate(8).scope()));
        t("scope identity", () -> s.scope() == a.scope());
        t("scope other", () -> a.scope().equals(b.scope()));
        t("scope hash", () -> a.scope().hashCode() == s.scope().hashCode());
        t("global scope", () -> Arena.global().scope() == Arena.global().scope());
        t("global alive", () -> Arena.global().scope().isAlive());
        t("global same arena", () -> Arena.global() == Arena.global());
        t("global accessible", () -> Arena.global().allocate(4).isAccessibleBy(new Thread()));
        t("shared accessible", () -> {
            try (Arena shared = Arena.ofShared()) {
                return shared.allocate(4).isAccessibleBy(new Thread());
            }
        });
        t("confined accessible", () -> a.allocate(4).isAccessibleBy(new Thread()));
        t("confined accessible self", () -> a.allocate(4).isAccessibleBy(Thread.currentThread()));
        t("global accessible null", () -> Arena.global().allocate(4).isAccessibleBy(null));
        a.close();
        b.close();
        t("closed eq", () -> s.equals(s.asReadOnly()));
    }

    static void threads() {
        Arena shared = Arena.ofShared();
        MemorySegment s = shared.allocate(8);
        other(() -> {
            s.set(JAVA_INT, 0, 5);
            t("shared from thread", () -> s.get(JAVA_INT, 0));
        });
        other(() -> shared.close());
        t("closed by thread", () -> s.get(JAVA_INT, 0));
        other(() -> {
            Arena mine = Arena.ofConfined();
            MemorySegment m = mine.allocate(4);
            t("confined in thread", () -> m.get(JAVA_INT, 0));
            mine.close();
        });
        MemorySegment g = Arena.global().allocate(4);
        other(() -> t("global from thread", () -> g.get(JAVA_INT, 0)));
    }
}
