import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Every type and byte order of a {@code byte[]} view, read and written through a handle in a
 * {@code static final} field: every offset around both ends of arrays of every small length, the
 * null array, and what is thrown.
 */
public class ByteViewAccess {
    private static final VarHandle SHORT_BIG =
            MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle SHORT_LITTLE =
            MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle CHAR_BIG =
            MethodHandles.byteArrayViewVarHandle(char[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle CHAR_LITTLE =
            MethodHandles.byteArrayViewVarHandle(char[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle INT_BIG =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT_LITTLE =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LONG_BIG =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle LONG_LITTLE =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle FLOAT_BIG =
            MethodHandles.byteArrayViewVarHandle(float[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle FLOAT_LITTLE =
            MethodHandles.byteArrayViewVarHandle(float[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle DOUBLE_BIG =
            MethodHandles.byteArrayViewVarHandle(double[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle DOUBLE_LITTLE =
            MethodHandles.byteArrayViewVarHandle(double[].class, ByteOrder.LITTLE_ENDIAN);

    private static byte[] bytes(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (0x81 + 13 * i);
        }
        return bytes;
    }

    /** The message of a null array's exception is each implementation's own. */
    private static String describe(RuntimeException e) {
        String name = e.getClass().getSimpleName();
        return e instanceof NullPointerException ? name : name + ": " + e.getMessage();
    }

    private static int[] offsets(int length) {
        int[] offsets = new int[length + 6];
        for (int i = 0; i < length + 2; i++) {
            offsets[i] = i - 1;
        }
        offsets[length + 2] = Integer.MIN_VALUE;
        offsets[length + 3] = Integer.MAX_VALUE;
        offsets[length + 4] = Integer.MAX_VALUE - 3;
        offsets[length + 5] = -8;
        return offsets;
    }

    private static void shortBig(byte[] bytes, int offset, int seed) {
        try {
            short read = (short) SHORT_BIG.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            short stored = (short) (seed * 0x1234 - 7000);
            SHORT_BIG.set(bytes, offset, stored);
            short read = (short) SHORT_BIG.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void shortLittle(byte[] bytes, int offset, int seed) {
        try {
            short read = (short) SHORT_LITTLE.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            short stored = (short) (seed * 0x1234 - 7000);
            SHORT_LITTLE.set(bytes, offset, stored);
            short read = (short) SHORT_LITTLE.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void charBig(byte[] bytes, int offset, int seed) {
        try {
            char read = (char) CHAR_BIG.get(bytes, offset);
            System.out.print(" " + (int) read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            char stored = (char) (0xfedc - seed * 0x101);
            CHAR_BIG.set(bytes, offset, stored);
            char read = (char) CHAR_BIG.get(bytes, offset);
            System.out.println(" " + (int) read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void charLittle(byte[] bytes, int offset, int seed) {
        try {
            char read = (char) CHAR_LITTLE.get(bytes, offset);
            System.out.print(" " + (int) read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            char stored = (char) (0xfedc - seed * 0x101);
            CHAR_LITTLE.set(bytes, offset, stored);
            char read = (char) CHAR_LITTLE.get(bytes, offset);
            System.out.println(" " + (int) read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void intBig(byte[] bytes, int offset, int seed) {
        try {
            int read = (int) INT_BIG.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            int stored = 0x80c0e0f1 + seed * 0x01020305;
            INT_BIG.set(bytes, offset, stored);
            int read = (int) INT_BIG.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void intLittle(byte[] bytes, int offset, int seed) {
        try {
            int read = (int) INT_LITTLE.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            int stored = 0x80c0e0f1 + seed * 0x01020305;
            INT_LITTLE.set(bytes, offset, stored);
            int read = (int) INT_LITTLE.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void longBig(byte[] bytes, int offset, int seed) {
        try {
            long read = (long) LONG_BIG.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            long stored = 0x8877665544332211L + seed * 0x0102030405060709L;
            LONG_BIG.set(bytes, offset, stored);
            long read = (long) LONG_BIG.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void longLittle(byte[] bytes, int offset, int seed) {
        try {
            long read = (long) LONG_LITTLE.get(bytes, offset);
            System.out.print(" " + read);
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            long stored = 0x8877665544332211L + seed * 0x0102030405060709L;
            LONG_LITTLE.set(bytes, offset, stored);
            long read = (long) LONG_LITTLE.get(bytes, offset);
            System.out.println(" " + read + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void floatBig(byte[] bytes, int offset, int seed) {
        try {
            float read = (float) FLOAT_BIG.get(bytes, offset);
            System.out.print(" " + Integer.toHexString(Float.floatToRawIntBits(read)));
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            float stored = Float.intBitsToFloat(0x7f800001 + seed);
            FLOAT_BIG.set(bytes, offset, stored);
            float read = (float) FLOAT_BIG.get(bytes, offset);
            System.out.println(" " + Integer.toHexString(Float.floatToRawIntBits(read)) + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void floatLittle(byte[] bytes, int offset, int seed) {
        try {
            float read = (float) FLOAT_LITTLE.get(bytes, offset);
            System.out.print(" " + Integer.toHexString(Float.floatToRawIntBits(read)));
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            float stored = Float.intBitsToFloat(0x7f800001 + seed);
            FLOAT_LITTLE.set(bytes, offset, stored);
            float read = (float) FLOAT_LITTLE.get(bytes, offset);
            System.out.println(" " + Integer.toHexString(Float.floatToRawIntBits(read)) + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void doubleBig(byte[] bytes, int offset, int seed) {
        try {
            double read = (double) DOUBLE_BIG.get(bytes, offset);
            System.out.print(" " + Long.toHexString(Double.doubleToRawLongBits(read)));
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            double stored = Double.longBitsToDouble(0x7ff0000000000001L + seed);
            DOUBLE_BIG.set(bytes, offset, stored);
            double read = (double) DOUBLE_BIG.get(bytes, offset);
            System.out.println(" " + Long.toHexString(Double.doubleToRawLongBits(read)) + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    private static void doubleLittle(byte[] bytes, int offset, int seed) {
        try {
            double read = (double) DOUBLE_LITTLE.get(bytes, offset);
            System.out.print(" " + Long.toHexString(Double.doubleToRawLongBits(read)));
        } catch (RuntimeException e) {
            System.out.print(" " + describe(e));
        }
        try {
            double stored = Double.longBitsToDouble(0x7ff0000000000001L + seed);
            DOUBLE_LITTLE.set(bytes, offset, stored);
            double read = (double) DOUBLE_LITTLE.get(bytes, offset);
            System.out.println(" " + Long.toHexString(Double.doubleToRawLongBits(read)) + " " + Arrays.toString(bytes));
        } catch (RuntimeException e) {
            System.out.println(" " + describe(e));
        }
    }

    public static void main(String[] args) {
        for (int length = 0; length <= 10; length++) {
            for (int offset : offsets(length)) {
                System.out.println("length " + length + " offset " + offset);
                shortBig(bytes(length), offset, offset & 7);
                shortLittle(bytes(length), offset, offset & 7);
                charBig(bytes(length), offset, offset & 7);
                charLittle(bytes(length), offset, offset & 7);
                intBig(bytes(length), offset, offset & 7);
                intLittle(bytes(length), offset, offset & 7);
                longBig(bytes(length), offset, offset & 7);
                longLittle(bytes(length), offset, offset & 7);
                floatBig(bytes(length), offset, offset & 7);
                floatLittle(bytes(length), offset, offset & 7);
                doubleBig(bytes(length), offset, offset & 7);
                doubleLittle(bytes(length), offset, offset & 7);
            }
        }
        shortBig(null, -1, 1);
        shortLittle(null, -1, 1);
        charBig(null, -1, 1);
        charLittle(null, -1, 1);
        intBig(null, -1, 1);
        intLittle(null, -1, 1);
        longBig(null, -1, 1);
        longLittle(null, -1, 1);
        floatBig(null, -1, 1);
        floatLittle(null, -1, 1);
        doubleBig(null, -1, 1);
        doubleLittle(null, -1, 1);
        // An access that throws leaves the array as it was, and a compiled loop still throws.
        byte[] bytes = bytes(32);
        long sum = 0;
        for (int i = 0; i < 20000; i++) {
            INT_BIG.set(bytes, i % 29, i);
            sum = sum * 31 + (long) LONG_LITTLE.get(bytes, i % 25);
        }
        System.out.println(sum + " " + Arrays.toString(bytes));
        try {
            for (int i = 0; i < 40; i++) {
                INT_LITTLE.set(bytes, i, -i);
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            System.out.println(e.getMessage() + " " + Arrays.toString(bytes));
        }
    }
}
