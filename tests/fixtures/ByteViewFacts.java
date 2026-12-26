import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * A write through a view of a {@code byte[]} changes its elements, so a value of an element read
 * before the write is not the value after it. Each method that shows one case calls itself, which
 * keeps it apart from its caller, and takes the array, a second name for it and the index it reads
 * as parameters, so both of its reads are of one element to the compiler. It reads its handle
 * first: reading a static field can initialize its class, which alone makes the compiler forget
 * the elements it has read.
 */
public class ByteViewFacts {
    private static final VarHandle SHORT =
            MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LONG =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final byte[] TABLE = {1, 2, 3, 4, 5, 6, 7, 8};

    private static VarHandle mutable = INT;

    private static String intWrite(byte[] a, byte[] alias, int at, int value, int depth) {
        if (depth > 0) {
            return intWrite(a, alias, at, value, depth - 1);
        }
        VarHandle view = INT;
        int before = a[at];
        view.set(alias, 0, value);
        return before + " " + a[at];
    }

    private static String shortWrite(byte[] a, byte[] alias, int at, short value, int depth) {
        if (depth > 0) {
            return shortWrite(a, alias, at, value, depth - 1);
        }
        VarHandle view = SHORT;
        int before = a[at];
        view.set(alias, 1, value);
        return before + " " + a[at];
    }

    /** A write of eight bytes at an offset that is not a multiple of eight. */
    private static String longWrite(byte[] a, byte[] alias, int at, long value, int depth) {
        if (depth > 0) {
            return longWrite(a, alias, at, value, depth - 1);
        }
        VarHandle view = LONG;
        int before = a[at];
        view.set(alias, 3, value);
        return before + " " + a[at];
    }

    private static String conditional(byte[] a, byte[] alias, int at, boolean write, int depth) {
        if (depth > 0) {
            return conditional(a, alias, at, write, depth - 1);
        }
        VarHandle view = INT;
        int before = a[at];
        if (write) {
            view.set(alias, 0, 0x55667788);
        }
        return before + " " + a[at];
    }

    /** The element is read before a loop and again in it, after the loop's write. */
    private static String loop(byte[] a, byte[] alias, int at, int rounds, int depth) {
        if (depth > 0) {
            return loop(a, alias, at, rounds, depth - 1);
        }
        VarHandle view = SHORT;
        int first = a[at];
        int sum = 0;
        for (int i = 0; i < rounds; i++) {
            view.set(alias, 0, (short) (i * 0x0101 + 0x2020));
            sum = sum * 7 + a[at];
        }
        return first + " " + sum;
    }

    private static String throughInterface(VarHandle handle, byte[] a, byte[] alias, int at,
            int depth) {
        if (depth > 0) {
            return throughInterface(handle, a, alias, at, depth - 1);
        }
        int before = a[at];
        handle.set(alias, 0, 0x11223344);
        return before + " " + a[at];
    }

    /** The write is in a method this one does not take in. */
    private static void deep(byte[] bytes, int value, int depth) {
        if (depth > 0) {
            deep(bytes, value, depth - 1);
        } else {
            INT.set(bytes, 0, value);
        }
    }

    private static String across(byte[] a, byte[] alias, int at, int depth) {
        if (depth > 0) {
            return across(a, alias, at, depth - 1);
        }
        int before = a[at];
        deep(alias, 0x21222324, 3);
        return before + " " + a[at];
    }

    /** The other way round: an element is stored and the view reads it. */
    private static String byteWrite(byte[] a, byte[] alias, int at, int depth) {
        if (depth > 0) {
            return byteWrite(a, alias, at, depth - 1);
        }
        int before = (int) INT.get(a, 1);
        alias[at]++;
        return before + " " + (int) INT.get(a, 1);
    }

    /** A write through one view, read through another that overlaps it. */
    private static String overlap(byte[] a, byte[] alias, int depth) {
        if (depth > 0) {
            return overlap(a, alias, depth - 1);
        }
        int before = (int) INT.get(a, 1);
        INT.set(alias, 2, 0x01020304);
        int after = (int) INT.get(a, 1);
        SHORT.set(alias, 4, (short) 0x0506);
        return before + " " + after + " " + (int) INT.get(a, 1);
    }

    private static long mixed(byte[] a, byte[] alias, int at) {
        long before = (long) LONG.get(a, 1);
        alias[at]++;
        long after = (long) LONG.get(a, 1);
        LONG.set(alias, 2, before ^ after);
        long last = (long) LONG.get(a, 1);
        return before * 31 + after * 7 + last + a[at];
    }

    private static int constant(int at) {
        int before = TABLE[at];
        INT.set(TABLE, 4, 0x11223344);
        return before * 1000 + TABLE[at];
    }

    private static byte[] bytes(int round) {
        byte[] a = new byte[16];
        for (int i = 0; i < a.length; i++) {
            a[i] = (byte) (round + i + 1);
        }
        return a;
    }

    public static void main(String[] args) {
        int depth = args.length;
        byte[] a = bytes(0);
        for (int at = 0; at < 4; at++) {
            System.out.println("int " + intWrite(a, a, at, 0x0a0b0c0d + at * 0x10101010, depth));
        }
        for (int at = 1; at < 3; at++) {
            System.out.println("short " + shortWrite(a, a, at, (short) (0x3132 + at), depth));
        }
        for (int at = 3; at < 11; at++) {
            System.out.println("long " + longWrite(a, a, at, 0x4142434445464748L + at * 0x1010101010101010L, depth));
        }
        a = bytes(1);
        System.out.println("conditional " + conditional(a, a, 2, args.length == 0, depth));
        System.out.println("not taken " + conditional(a, a, 2, args.length != 0, depth));
        System.out.println("loop " + loop(a, a, 1, 5, depth));
        System.out.println("interface " + throughInterface(mutable, bytes(2), a, 1, depth));
        System.out.println("interface, one array " + throughInterface(mutable, a, a, 1, depth));
        a = bytes(3);
        System.out.println("across " + across(a, a, 1, depth));
        System.out.println("byte write " + byteWrite(a, a, 4, depth));
        System.out.println("overlap " + overlap(a, a, depth));
        System.out.println("constant " + constant(5 + args.length));

        long sum = 0;
        byte[] b = new byte[16];
        for (int i = 0; i < 2000; i++) {
            Arrays.fill(b, (byte) i);
            sum = sum * 31 + mixed(b, b, 4);
            System.arraycopy(b, 2, b, 1, 8);
            sum ^= (long) LONG.get(b, 1);
        }
        System.out.println("mixed " + sum);
    }
}
