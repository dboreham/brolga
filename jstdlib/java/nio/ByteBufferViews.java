package java.nio;

import brolga.internal.Inline;
import java.util.Objects;

/**
 * The reads and writes of the handles of {@code MethodHandles.byteBufferViewVarHandle}. Each
 * checks its index against the buffer's limit in Java and then makes one unaligned access of the
 * array behind the buffer, which the compiler puts in place of the call of the private
 * {@code load} or {@code store} method. The compiler refuses its own code unless
 * {@code index < 0} and {@code index > limit - size} stand in the same method before it. The
 * order of the checks is what a probe prints on a JVM (fixture BufferViewModes).
 */
final class ByteBufferViews {
    private ByteBufferViews() {
    }

    private static IndexOutOfBoundsException outOfBounds(int index, int length) {
        return new IndexOutOfBoundsException("Index " + index + " out of bounds for length " + length);
    }

    /**
     * What an access mode that orders something throws on {@code buffer}. Only a direct buffer
     * has these modes, and this library makes none (issue #51).
     */
    static Throwable refusedOrdered(ByteBuffer buffer) {
        Objects.requireNonNull(buffer);
        return new IllegalStateException("Atomic access not supported for heap buffer");
    }

    @Inline
    static short getShortBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        return loadShortBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setShortBig(ByteBuffer buffer, int index, short value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        storeShortBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static short loadShortBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeShortBig(byte[] bytes, int index, short value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static short getShortLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        return loadShortLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setShortLittle(ByteBuffer buffer, int index, short value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        storeShortLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static short loadShortLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeShortLittle(byte[] bytes, int index, short value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static char getCharBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        return loadCharBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setCharBig(ByteBuffer buffer, int index, char value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        storeCharBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static char loadCharBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeCharBig(byte[] bytes, int index, char value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static char getCharLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        return loadCharLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setCharLittle(ByteBuffer buffer, int index, char value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 2) {
            throw outOfBounds(index, buffer.limit() - 1);
        }
        storeCharLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static char loadCharLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeCharLittle(byte[] bytes, int index, char value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static int getIntBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        return loadIntBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setIntBig(ByteBuffer buffer, int index, int value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        storeIntBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static int loadIntBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeIntBig(byte[] bytes, int index, int value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static int getIntLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        return loadIntLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setIntLittle(ByteBuffer buffer, int index, int value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        storeIntLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static int loadIntLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeIntLittle(byte[] bytes, int index, int value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static long getLongBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        return loadLongBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setLongBig(ByteBuffer buffer, int index, long value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        storeLongBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static long loadLongBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeLongBig(byte[] bytes, int index, long value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static long getLongLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        return loadLongLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setLongLittle(ByteBuffer buffer, int index, long value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        storeLongLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static long loadLongLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeLongLittle(byte[] bytes, int index, long value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static float getFloatBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        return loadFloatBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setFloatBig(ByteBuffer buffer, int index, float value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        storeFloatBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static float loadFloatBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeFloatBig(byte[] bytes, int index, float value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static float getFloatLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        return loadFloatLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setFloatLittle(ByteBuffer buffer, int index, float value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 4) {
            throw outOfBounds(index, buffer.limit() - 3);
        }
        storeFloatLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static float loadFloatLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeFloatLittle(byte[] bytes, int index, float value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static double getDoubleBig(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        return loadDoubleBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setDoubleBig(ByteBuffer buffer, int index, double value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        storeDoubleBig(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static double loadDoubleBig(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeDoubleBig(byte[] bytes, int index, double value) {
        throw new Error("the compiler replaces every call of this method");
    }

    @Inline
    static double getDoubleLittle(ByteBuffer buffer, int index) {
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        return loadDoubleLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index);
    }

    @Inline
    static void setDoubleLittle(ByteBuffer buffer, int index, double value) {
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index > buffer.limit() - 8) {
            throw outOfBounds(index, buffer.limit() - 7);
        }
        storeDoubleLittle(buffer.arrayImpl(), buffer.arrayOffsetImpl() + index, value);
    }

    private static double loadDoubleLittle(byte[] bytes, int index) {
        throw new Error("the compiler replaces every call of this method");
    }

    private static void storeDoubleLittle(byte[] bytes, int index, double value) {
        throw new Error("the compiler replaces every call of this method");
    }
}
