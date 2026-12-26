import java.lang.foreign.*;
import java.nio.ByteOrder;
import static java.lang.foreign.ValueLayout.*;
import static java.lang.foreign.MemoryLayout.PathElement.*;

// Loads and stores in native memory, what each one checks and in which order.
public class ForeignAccess {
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

    static void v(String name, Runnable r) {
        t(name, () -> { r.run(); return "ok"; });
    }

    static void other(Runnable r) {
        Thread th = new Thread(r);
        th.start();
        try { th.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
    }

    public static void main(String[] args) throws Throwable {
        allocation();
        refusals();
        order();
        index();
        values();
    }

    // No system grants 1L << 62 bytes. Some grant a size like 1L << 45, and a JVM then dies while it
    // fills all of it with zeros: macOS does, and Linux with vm.overcommit_memory = 1. An alignment
    // of 1L << 40 is granted there too, but not to a test program, whose address space is limited.
    static void allocation() {
        Arena a = Arena.ofConfined();
        long[] sizes = {-1, Long.MIN_VALUE, 0, 1, Long.MAX_VALUE, Long.MAX_VALUE - 6, Long.MAX_VALUE - 7, Long.MAX_VALUE - 15,
            Long.MAX_VALUE - 4095, 1L << 62};
        for (long size : sizes) {
            t("alloc size " + size, () -> a.allocate(size).byteSize());
            t("alloc size " + size + " align 16", () -> a.allocate(size, 16).byteSize());
            t("alloc size " + size + " align 4096", () -> a.allocate(size, 4096).byteSize());
        }
        long[] aligns = {0, -1, -8, 3, 6, Long.MIN_VALUE, 1, 2, 64, 4096, 1L << 20, 1L << 62};
        for (long align : aligns) {
            t("alloc 8 align " + align, () -> { var s = a.allocate(8, align); return s.byteSize() + " rem " + (align > 0 ? s.address() % align : -1); });
            t("alloc 0 align " + align, () -> { var s = a.allocate(0, align); return s.byteSize() + " rem " + (align > 0 ? s.address() % align : -1); });
        }
        t("zero size distinct", () -> a.allocate(0).address() == a.allocate(0).address());
        t("zero size nonzero", () -> a.allocate(0).address() != 0);
        t("zero size get", () -> a.allocate(0).get(JAVA_BYTE, 0));
        t("zeroed", () -> { long sum = 0; var s = a.allocate(100000); for (int i = 0; i < 100000; i++) sum += s.get(JAVA_BYTE, i); return sum; });
        a.close();
        t("alloc after close", () -> a.allocate(8));
        t("alloc -1 after close", () -> a.allocate(-1));
        t("alloc align 3 after close", () -> a.allocate(8, 3));
        t("global -1", () -> Arena.global().allocate(-1));
        t("shared -1", () -> Arena.ofShared().allocate(-1));
    }


    static void refusals() {
        for (long align : new long[] {16, 32}) {
            t("refused " + align, () -> Arena.global().allocate((1L << 62) + 9, align));
        }
        t("neg and bad alignment", () -> Arena.global().allocate(-1, 3));
    }

    static void order() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(8, 8);
        MemorySegment ro = s.asReadOnly();
        t("oob 8", () -> s.get(JAVA_INT, 8));
        t("oob 5", () -> s.get(JAVA_INT, 5));
        t("oob -1", () -> s.get(JAVA_INT, -1));
        t("oob min", () -> s.get(JAVA_INT, Long.MIN_VALUE));
        t("oob max", () -> s.get(JAVA_INT, Long.MAX_VALUE));
        t("oob max-3", () -> s.get(JAVA_INT, Long.MAX_VALUE - 3));
        t("oob byte 8", () -> s.get(JAVA_BYTE, 8));
        t("oob bool 8", () -> s.get(JAVA_BOOLEAN, 8));
        t("oob long 1", () -> s.get(JAVA_LONG, 1));
        t("oob addr 1", () -> s.get(ADDRESS, 1));
        t("misaligned int 2", () -> s.get(JAVA_INT, 2));
        t("misaligned char 1", () -> s.get(JAVA_CHAR, 1));
        t("misaligned addr 4", () -> s.asSlice(0, 8).get(ADDRESS.withByteAlignment(16), 0));
        t("misaligned+oob", () -> s.get(JAVA_INT, 7));
        v("set oob", () -> s.set(JAVA_INT, 8, 1));
        v("set misaligned", () -> s.set(JAVA_INT, 2, 1));
        v("set ro", () -> ro.set(JAVA_INT, 0, 1));
        v("set ro oob", () -> ro.set(JAVA_INT, 8, 1));
        v("set ro misaligned", () -> ro.set(JAVA_INT, 2, 1));
        other(() -> {
            t("thread get", () -> s.get(JAVA_INT, 0));
            t("thread get oob", () -> s.get(JAVA_INT, 8));
            t("thread get misaligned", () -> s.get(JAVA_INT, 2));
            v("thread set ro", () -> ro.set(JAVA_INT, 0, 1));
            v("thread close", () -> a.close());
            t("thread alloc", () -> a.allocate(8));
            t("thread alloc -1", () -> a.allocate(-1));
            t("thread accessible", () -> s.isAccessibleBy(Thread.currentThread()));
            t("thread getString", () -> s.getString(0));
            t("thread alive", () -> s.scope().isAlive());
            t("thread slice", () -> s.asSlice(0, 4).byteSize());
        });
        t("accessible null", () -> s.isAccessibleBy(null));
        a.close();
        t("closed get", () -> s.get(JAVA_INT, 0));
        t("closed oob", () -> s.get(JAVA_INT, 8));
        t("closed misaligned", () -> s.get(JAVA_INT, 2));
        v("closed set ro", () -> ro.set(JAVA_INT, 0, 1));
        v("closed set oob", () -> s.set(JAVA_INT, 8, 1));
        other(() -> {
            t("closed thread get", () -> s.get(JAVA_INT, 0));
            v("closed thread close", () -> a.close());
            t("closed thread alloc", () -> a.allocate(8));
        });
        v("close twice", () -> a.close());
        v("close global", () -> Arena.global().close());
        t("closed address", () -> s.address() != 0);
        t("closed size", () -> s.byteSize());
        t("closed slice", () -> s.asSlice(4).byteSize());
        t("closed ro", () -> s.asReadOnly().isReadOnly());
        t("closed alive", () -> s.scope().isAlive());
        t("closed native", () -> s.isNative());
        t("closed accessible", () -> s.isAccessibleBy(Thread.currentThread()));
        t("closed toString", () -> s.toString());
        t("ro toString", () -> ro.toString());
        t("closed getString", () -> s.getString(0));
        v("closed setString", () -> s.setString(0, "a"));
        t("closed getString -1", () -> s.getString(-1));
        v("closed setString long", () -> s.setString(0, "abcdefghijk"));
        t("closed getAddr", () -> s.get(ADDRESS, 0));
    }

    static void index() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(16, 16);
        s.set(JAVA_INT, 0, 7);
        s.set(JAVA_INT, 4, 8);
        t("idx 1", () -> s.getAtIndex(JAVA_INT, 1));
        t("idx 4", () -> s.getAtIndex(JAVA_INT, 4));
        t("idx -1", () -> s.getAtIndex(JAVA_INT, -1));
        t("idx 1<<62", () -> s.getAtIndex(JAVA_INT, 1L << 62));
        t("idx 1<<61", () -> s.getAtIndex(JAVA_INT, 1L << 61));
        t("idx max", () -> s.getAtIndex(JAVA_INT, Long.MAX_VALUE));
        t("idx min", () -> s.getAtIndex(JAVA_INT, Long.MIN_VALUE));
        t("idx long 1<<61", () -> s.getAtIndex(JAVA_LONG, 1L << 61));
        t("idx byte max", () -> s.getAtIndex(JAVA_BYTE, Long.MAX_VALUE));
        v("set idx 1<<62", () -> s.setAtIndex(JAVA_INT, 1L << 62, 1));
        v("set idx -1", () -> s.setAtIndex(JAVA_INT, -1, 1));
        t("after", () -> s.get(JAVA_INT, 0));
        t("idx overaligned", () -> s.getAtIndex(JAVA_INT.withByteAlignment(8), 0));
        t("idx overaligned 1", () -> s.getAtIndex(JAVA_INT.withByteAlignment(8), 1));
        t("get overaligned 0", () -> s.get(JAVA_INT.withByteAlignment(8), 0));
        t("get overaligned 4", () -> s.get(JAVA_INT.withByteAlignment(8), 4));
        v("set idx overaligned", () -> s.setAtIndex(JAVA_INT.withByteAlignment(8), 0, 1));
        t("idx overaligned oob", () -> s.getAtIndex(JAVA_INT.withByteAlignment(8), 100));
        t("idx underaligned", () -> s.getAtIndex(JAVA_INT_UNALIGNED, 1));
        t("idx big", () -> Integer.toHexString(s.getAtIndex(JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN), 0)));
        t("bool 7", () -> s.get(JAVA_BOOLEAN, 0));
        t("bool 0", () -> s.get(JAVA_BOOLEAN, 1));
        v("set float nan", () -> s.set(JAVA_FLOAT, 0, Float.intBitsToFloat(0x7fc00001)));
        t("nan bits", () -> Integer.toHexString(s.get(JAVA_INT, 0)));
        a.close();
        t("closed idx overaligned", () -> s.getAtIndex(JAVA_INT.withByteAlignment(8), 0));
        t("closed idx overflow", () -> s.getAtIndex(JAVA_INT, 1L << 62));
    }


    static void values() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(32, 8);
        s.set(JAVA_BOOLEAN, 0, true);
        s.set(JAVA_BYTE, 1, (byte) -2);
        s.set(JAVA_CHAR, 2, '\u20ac');
        s.set(JAVA_SHORT, 4, (short) -3);
        s.set(JAVA_INT, 8, -4);
        s.set(JAVA_FLOAT, 12, -0.0f);
        s.set(JAVA_LONG, 16, Long.MIN_VALUE + 5);
        s.set(JAVA_DOUBLE, 24, Math.PI);
        t("values", () -> "" + s.get(JAVA_BOOLEAN, 0) + " " + s.get(JAVA_BYTE, 1) + " " + (int) s.get(JAVA_CHAR, 2) + " "
                + s.get(JAVA_SHORT, 4) + " " + s.get(JAVA_INT, 8) + " " + s.get(JAVA_FLOAT, 12) + " "
                + s.get(JAVA_LONG, 16) + " " + s.get(JAVA_DOUBLE, 24));
        ByteOrder other = ByteOrder.BIG_ENDIAN;
        s.set(JAVA_CHAR.withOrder(other), 2, 'a');
        s.set(JAVA_SHORT.withOrder(other), 4, (short) 0x0102);
        s.set(JAVA_INT.withOrder(other), 8, 0x01020304);
        s.set(JAVA_FLOAT.withOrder(other), 12, 1.5f);
        s.set(JAVA_LONG.withOrder(other), 16, 0x0102030405060708L);
        s.set(JAVA_DOUBLE.withOrder(other), 24, 2.5);
        t("big endian", () -> "" + s.get(JAVA_CHAR.withOrder(other), 2) + " " + s.get(JAVA_SHORT.withOrder(other), 4) + " "
                + s.get(JAVA_INT.withOrder(other), 8) + " " + s.get(JAVA_FLOAT.withOrder(other), 12) + " "
                + s.get(JAVA_LONG.withOrder(other), 16) + " " + s.get(JAVA_DOUBLE.withOrder(other), 24));
        t("bytes", () -> {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 32; i++) {
                out.append(s.get(JAVA_BYTE, i)).append(' ');
            }
            return out.toString();
        });
        t("at index", () -> {
            s.setAtIndex(JAVA_CHAR, 3, 'z');
            s.setAtIndex(JAVA_DOUBLE, 3, 8.5);
            s.setAtIndex(JAVA_BOOLEAN, 1, true);
            return "" + s.getAtIndex(JAVA_CHAR, 3) + s.getAtIndex(JAVA_DOUBLE, 3) + s.getAtIndex(JAVA_BOOLEAN, 1)
                    + s.getAtIndex(JAVA_BYTE, 1) + " " + s.getAtIndex(JAVA_SHORT, 2) + " " + s.getAtIndex(JAVA_FLOAT, 3)
                    + " " + s.getAtIndex(JAVA_LONG, 2);
        });
        v("set overflow", () -> s.setAtIndex(JAVA_LONG, 1L << 61, 9));
        t("wrapped", () -> s.get(JAVA_LONG, 0) + " " + s.getAtIndex(JAVA_LONG, 1L << 61));
        a.close();
    }
}
