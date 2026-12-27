package brolga.internal;

import java.lang.invoke.VarHandle;

/**
 * The reads and writes of the handles of {@code MethodHandles.byteArrayViewVarHandle}. Each
 * checks its array and index in Java and then makes one unaligned access, which the compiler
 * puts in place of the call of the private {@code load} or {@code store} method. The access checks
 * nothing, and the compiler refuses its own code unless {@code index < 0} and
 * {@code index > bytes.length - size} stand in the same method before it.
 */
public final class ByteViews {
    private ByteViews() {
    }

    /**
     * Makes a handle that reads and writes {@code type} in a byte array. The class of the handle
     * exists only in a compiled program, so Java code can't create one. The compiler generates the
     * method that does, and replaces every call of this one with a call of it. This body never
     * runs.
     */
    public static VarHandle make(Class<?> type, boolean bigEndian) {
        throw new Error("the compiler replaces every call of make");
    }

    /** The same for the handles of {@code MethodHandles.byteBufferViewVarHandle}. */
    public static VarHandle makeOverBuffer(Class<?> type, boolean bigEndian) {
        throw new Error("the compiler replaces every call of makeOverBuffer");
    }

    private static NullPointerException nullArray() {
        return new NullPointerException("the byte array is null");
    }

    private static ArrayIndexOutOfBoundsException outOfBounds(int index, int length) {
        return new ArrayIndexOutOfBoundsException("Index " + index + " out of bounds for length " + length);
    }

    @Inline
    public static short getShortBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        return loadShortBig(bytes, index);
    }

    @Inline
    public static void setShortBig(byte[] bytes, int index, short value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        storeShortBig(bytes, index, value);
    }

    private static short loadShortBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeShortBig(byte[] bytes, int index, short value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static short getShortLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        return loadShortLittle(bytes, index);
    }

    @Inline
    public static void setShortLittle(byte[] bytes, int index, short value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        storeShortLittle(bytes, index, value);
    }

    private static short loadShortLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeShortLittle(byte[] bytes, int index, short value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static char getCharBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        return loadCharBig(bytes, index);
    }

    @Inline
    public static void setCharBig(byte[] bytes, int index, char value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        storeCharBig(bytes, index, value);
    }

    private static char loadCharBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeCharBig(byte[] bytes, int index, char value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static char getCharLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        return loadCharLittle(bytes, index);
    }

    @Inline
    public static void setCharLittle(byte[] bytes, int index, char value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 2) {
            throw outOfBounds(index, bytes.length - 1);
        }
        storeCharLittle(bytes, index, value);
    }

    private static char loadCharLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeCharLittle(byte[] bytes, int index, char value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static int getIntBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        return loadIntBig(bytes, index);
    }

    @Inline
    public static void setIntBig(byte[] bytes, int index, int value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        storeIntBig(bytes, index, value);
    }

    private static int loadIntBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeIntBig(byte[] bytes, int index, int value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static int getIntLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        return loadIntLittle(bytes, index);
    }

    @Inline
    public static void setIntLittle(byte[] bytes, int index, int value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        storeIntLittle(bytes, index, value);
    }

    private static int loadIntLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeIntLittle(byte[] bytes, int index, int value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static long getLongBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        return loadLongBig(bytes, index);
    }

    @Inline
    public static void setLongBig(byte[] bytes, int index, long value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        storeLongBig(bytes, index, value);
    }

    private static long loadLongBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeLongBig(byte[] bytes, int index, long value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static long getLongLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        return loadLongLittle(bytes, index);
    }

    @Inline
    public static void setLongLittle(byte[] bytes, int index, long value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        storeLongLittle(bytes, index, value);
    }

    private static long loadLongLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeLongLittle(byte[] bytes, int index, long value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static float getFloatBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        return loadFloatBig(bytes, index);
    }

    @Inline
    public static void setFloatBig(byte[] bytes, int index, float value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        storeFloatBig(bytes, index, value);
    }

    private static float loadFloatBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeFloatBig(byte[] bytes, int index, float value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static float getFloatLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        return loadFloatLittle(bytes, index);
    }

    @Inline
    public static void setFloatLittle(byte[] bytes, int index, float value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 4) {
            throw outOfBounds(index, bytes.length - 3);
        }
        storeFloatLittle(bytes, index, value);
    }

    private static float loadFloatLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeFloatLittle(byte[] bytes, int index, float value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static double getDoubleBig(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        return loadDoubleBig(bytes, index);
    }

    @Inline
    public static void setDoubleBig(byte[] bytes, int index, double value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        storeDoubleBig(bytes, index, value);
    }

    private static double loadDoubleBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeDoubleBig(byte[] bytes, int index, double value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    public static double getDoubleLittle(byte[] bytes, int index) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        return loadDoubleLittle(bytes, index);
    }

    @Inline
    public static void setDoubleLittle(byte[] bytes, int index, double value) {
        if (bytes == null) {
            throw nullArray();
        }
        if (index < 0 || index > bytes.length - 8) {
            throw outOfBounds(index, bytes.length - 7);
        }
        storeDoubleLittle(bytes, index, value);
    }

    private static double loadDoubleLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeDoubleLittle(byte[] bytes, int index, double value) {
        throw new Error("the compiler replaces every call of this method");
    }
}
