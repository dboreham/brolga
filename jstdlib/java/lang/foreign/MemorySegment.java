package java.lang.foreign;

import brolga.internal.foreign.Lifetime;
import brolga.internal.foreign.Region;
import java.nio.charset.Charset;
import java.util.function.Consumer;

/** A region of memory with bounds and a lifetime. Here it is always outside the heap. */
public interface MemorySegment {
    MemorySegment NULL = new Region(0, 0, Lifetime.GLOBAL, false);

    static MemorySegment ofAddress(long address) {
        return new Region(address, 0, Lifetime.GLOBAL, false);
    }

    static void copy(MemorySegment srcSegment, long srcOffset, MemorySegment dstSegment, long dstOffset,
            long bytes) {
        Region.copy(srcSegment, srcOffset, dstSegment, dstOffset, bytes);
    }

    static void copy(MemorySegment srcSegment, ValueLayout srcElementLayout, long srcOffset,
            MemorySegment dstSegment, ValueLayout dstElementLayout, long dstOffset, long elementCount) {
        Region.copy(srcSegment, srcElementLayout, srcOffset, dstSegment, dstElementLayout, dstOffset,
                elementCount);
    }

    static void copy(MemorySegment srcSegment, ValueLayout srcLayout, long srcOffset, Object dstArray,
            int dstIndex, int elementCount) {
        Region.copy(srcSegment, srcLayout, srcOffset, dstArray, dstIndex, elementCount);
    }

    static void copy(Object srcArray, int srcIndex, MemorySegment dstSegment, ValueLayout dstLayout,
            long dstOffset, int elementCount) {
        Region.copy(srcArray, srcIndex, dstSegment, dstLayout, dstOffset, elementCount);
    }

    static long mismatch(MemorySegment srcSegment, long srcFromOffset, long srcToOffset,
            MemorySegment dstSegment, long dstFromOffset, long dstToOffset) {
        return Region.mismatch(srcSegment, srcFromOffset, srcToOffset, dstSegment, dstFromOffset,
                dstToOffset);
    }

    /** A lifetime, which many segments may share. */
    interface Scope {
        boolean isAlive();

        @Override
        boolean equals(Object other);

        @Override
        int hashCode();
    }

    long address();

    long byteSize();

    Scope scope();

    boolean isNative();

    boolean isReadOnly();

    boolean isAccessibleBy(Thread thread);

    MemorySegment asReadOnly();

    MemorySegment asSlice(long offset);

    MemorySegment asSlice(long offset, long newSize);

    MemorySegment asSlice(long offset, long newSize, long byteAlignment);

    MemorySegment asSlice(long offset, MemoryLayout layout);

    MemorySegment reinterpret(long newSize);

    MemorySegment reinterpret(Arena arena, Consumer<MemorySegment> cleanup);

    MemorySegment reinterpret(long newSize, Arena arena, Consumer<MemorySegment> cleanup);

    boolean get(ValueLayout.OfBoolean layout, long offset);

    void set(ValueLayout.OfBoolean layout, long offset, boolean value);

    boolean getAtIndex(ValueLayout.OfBoolean layout, long index);

    void setAtIndex(ValueLayout.OfBoolean layout, long index, boolean value);

    byte get(ValueLayout.OfByte layout, long offset);

    void set(ValueLayout.OfByte layout, long offset, byte value);

    byte getAtIndex(ValueLayout.OfByte layout, long index);

    void setAtIndex(ValueLayout.OfByte layout, long index, byte value);

    char get(ValueLayout.OfChar layout, long offset);

    void set(ValueLayout.OfChar layout, long offset, char value);

    char getAtIndex(ValueLayout.OfChar layout, long index);

    void setAtIndex(ValueLayout.OfChar layout, long index, char value);

    short get(ValueLayout.OfShort layout, long offset);

    void set(ValueLayout.OfShort layout, long offset, short value);

    short getAtIndex(ValueLayout.OfShort layout, long index);

    void setAtIndex(ValueLayout.OfShort layout, long index, short value);

    int get(ValueLayout.OfInt layout, long offset);

    void set(ValueLayout.OfInt layout, long offset, int value);

    int getAtIndex(ValueLayout.OfInt layout, long index);

    void setAtIndex(ValueLayout.OfInt layout, long index, int value);

    long get(ValueLayout.OfLong layout, long offset);

    void set(ValueLayout.OfLong layout, long offset, long value);

    long getAtIndex(ValueLayout.OfLong layout, long index);

    void setAtIndex(ValueLayout.OfLong layout, long index, long value);

    float get(ValueLayout.OfFloat layout, long offset);

    void set(ValueLayout.OfFloat layout, long offset, float value);

    float getAtIndex(ValueLayout.OfFloat layout, long index);

    void setAtIndex(ValueLayout.OfFloat layout, long index, float value);

    double get(ValueLayout.OfDouble layout, long offset);

    void set(ValueLayout.OfDouble layout, long offset, double value);

    double getAtIndex(ValueLayout.OfDouble layout, long index);

    void setAtIndex(ValueLayout.OfDouble layout, long index, double value);

    MemorySegment get(AddressLayout layout, long offset);

    void set(AddressLayout layout, long offset, MemorySegment value);

    MemorySegment getAtIndex(AddressLayout layout, long index);

    void setAtIndex(AddressLayout layout, long index, MemorySegment value);

    MemorySegment fill(byte value);

    MemorySegment copyFrom(MemorySegment src);

    long mismatch(MemorySegment other);

    byte[] toArray(ValueLayout.OfByte elementLayout);

    short[] toArray(ValueLayout.OfShort elementLayout);

    char[] toArray(ValueLayout.OfChar elementLayout);

    int[] toArray(ValueLayout.OfInt elementLayout);

    float[] toArray(ValueLayout.OfFloat elementLayout);

    long[] toArray(ValueLayout.OfLong elementLayout);

    double[] toArray(ValueLayout.OfDouble elementLayout);

    String getString(long offset);

    String getString(long offset, Charset charset);

    void setString(long offset, String str);

    void setString(long offset, String str, Charset charset);

    @Override
    boolean equals(Object other);

    @Override
    int hashCode();
}
