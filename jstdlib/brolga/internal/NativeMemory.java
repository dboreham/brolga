package brolga.internal;

/**
 * Memory outside the heap, which {@code java.lang.foreign} allocates, reads and writes. Nothing
 * here checks an address or a length, so a caller checks the segment first. The compiler makes
 * each load and store one instruction.
 */
public final class NativeMemory {
    private NativeMemory() {
    }

    /**
     * Returns the address of {@code size} zeroed bytes, aligned for any primitive, or 0 when the
     * system refuses. A {@code permanent} block is never freed.
     */
    public static native long allocate(long size, boolean permanent);

    public static native void free(long address);

    /**
     * Copies {@code bytes} bytes, as if through a temporary. A {@code unit} of 2, 4 or 8
     * reverses the bytes of each element of that size, and one of 1 leaves them alone.
     */
    public static native void copy(long from, long to, long bytes, int unit);

    /**
     * Copies {@code count} elements of a primitive array, from {@code index} on, to {@code to}.
     * The array must hold them.
     */
    public static native void copyFromArray(Object array, int index, long to, int count, boolean reversed);

    /**
     * Copies {@code count} elements into a primitive array, from {@code index} on. The array must
     * have room for them.
     */
    public static native void copyToArray(long from, Object array, int index, int count, boolean reversed);

    /**
     * The type descriptor of the elements of {@code array}, such as {@code 'I'}, when it is an
     * array of a primitive type, and 0 when it is anything else.
     */
    public static native int primitiveElement(Object array);

    /** The length of an array. */
    public static native int arrayLength(Object array);

    public static native void fill(long address, long bytes, byte value);

    /** The offset of the first byte that differs between two ranges, or -1 when none does. */
    public static native long mismatch(long first, long second, long bytes);

    public static native byte getByte(long address);

    public static native short getShort(long address);

    public static native int getInt(long address);

    public static native long getLong(long address);

    public static native float getFloat(long address);

    public static native double getDouble(long address);

    public static native void putByte(long address, byte value);

    public static native void putShort(long address, short value);

    public static native void putInt(long address, int value);

    public static native void putLong(long address, long value);

    public static native void putFloat(long address, float value);

    public static native void putDouble(long address, double value);
}
