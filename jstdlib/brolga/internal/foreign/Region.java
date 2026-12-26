package brolga.internal.foreign;

import brolga.internal.Classes;
import brolga.internal.Inline;
import brolga.internal.NativeMemory;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.ValueLayout;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A segment of native memory: an address, a size, a lifetime and whether it may be written. It is
 * the only kind of segment, so every call on a {@code MemorySegment} has one target.
 *
 * <p>Every load and store goes through {@link #readable} or {@link #writable}, which check in the
 * order a JVM does: read-only, bounds, alignment, thread, lifetime. Arguments that a JVM rejects
 * before any of these are read first by the caller.
 */
public final class Region implements MemorySegment {
    private final long base;
    private final long length;
    private final Lifetime lifetime;
    private final boolean readOnly;

    public Region(long base, long length, Lifetime lifetime, boolean readOnly) {
        this.base = base;
        this.length = length;
        this.lifetime = lifetime;
        this.readOnly = readOnly;
    }

    @Inline
    private long readable(MemoryLayout layout, long alignment, long offset, long size) {
        // "offset < 0 || offset > length - size" as one test of a sign, since an access in a loop
        // makes it every time. With neither of the first two terms negative, the third cannot wrap.
        long room = length - size;
        if ((int) ((offset | room | (room - offset)) >>> 63) != 0) {
            throw outOfBounds(offset, size);
        }
        long at = base + offset;
        if ((at & (alignment - 1)) != 0) {
            throw misaligned(layout, alignment, offset);
        }
        lifetime.checkOpen();
        return at;
    }

    @Inline
    private long writable(MemoryLayout layout, long alignment, long offset, long size) {
        if (readOnly) {
            throw unwritable();
        }
        return readable(layout, alignment, offset, size);
    }

    // These three throw and never return, so the compiler leaves them out of line, and the code
    // that builds a message stays out of the loops the accesses are in.

    private IndexOutOfBoundsException outOfBounds(long offset, long size) {
        throw new IndexOutOfBoundsException("Out of bound access on segment " + this
                + "; new offset = " + offset + "; new length = " + size);
    }

    private IllegalArgumentException misaligned(MemoryLayout layout, long alignment, long offset) {
        throw new IllegalArgumentException("Target offset " + offset + " is incompatible with alignment constraint "
                + alignment + " (of " + layout + ") for segment " + this);
    }

    private static IllegalArgumentException unwritable() {
        throw new IllegalArgumentException("Attempt to write a read-only segment");
    }

    private static IndexOutOfBoundsException negative(String what, long value) {
        throw new IndexOutOfBoundsException("The provided " + what + " is negative: " + value);
    }

    private static IllegalArgumentException coarse() {
        throw new IllegalArgumentException("Layout alignment greater than its size");
    }

    /** The offset of element {@code index}. A product past a {@code long} wraps, as on a JVM. */
    @Inline
    private static long indexed(MemoryLayout layout, long index, long size) {
        if (layout.byteAlignment() > size) {
            throw coarse();
        }
        return index * size;
    }

    @Inline
    @Override
    public boolean get(ValueLayout.OfBoolean layout, long offset) {
        Scalar value = (Scalar) layout;
        long at = readable(layout, value.alignment, offset, 1);
        return NativeMemory.getByte(at) != 0;
    }

    @Inline
    @Override
    public void set(ValueLayout.OfBoolean layout, long offset, boolean x) {
        Scalar value = (Scalar) layout;
        NativeMemory.putByte(writable(layout, value.alignment, offset, 1), (byte) (x ? 1 : 0));
    }

    @Inline
    @Override
    public boolean getAtIndex(ValueLayout.OfBoolean layout, long index) {
        return get(layout, indexed(layout, index, 1));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfBoolean layout, long index, boolean x) {
        set(layout, indexed(layout, index, 1), x);
    }

    @Inline
    @Override
    public byte get(ValueLayout.OfByte layout, long offset) {
        Scalar value = (Scalar) layout;
        return NativeMemory.getByte(readable(layout, value.alignment, offset, 1));
    }

    @Inline
    @Override
    public void set(ValueLayout.OfByte layout, long offset, byte x) {
        Scalar value = (Scalar) layout;
        NativeMemory.putByte(writable(layout, value.alignment, offset, 1), x);
    }

    @Inline
    @Override
    public byte getAtIndex(ValueLayout.OfByte layout, long index) {
        return get(layout, indexed(layout, index, 1));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfByte layout, long index, byte x) {
        set(layout, indexed(layout, index, 1), x);
    }

    @Inline
    @Override
    public char get(ValueLayout.OfChar layout, long offset) {
        Scalar value = (Scalar) layout;
        char bits = (char) NativeMemory.getShort(readable(layout, value.alignment, offset, 2));
        return value.swapped ? Character.reverseBytes(bits) : bits;
    }

    @Inline
    @Override
    public void set(ValueLayout.OfChar layout, long offset, char x) {
        Scalar value = (Scalar) layout;
        short bits = value.swapped ? Short.reverseBytes((short) x) : (short) x;
        NativeMemory.putShort(writable(layout, value.alignment, offset, 2), bits);
    }

    @Inline
    @Override
    public char getAtIndex(ValueLayout.OfChar layout, long index) {
        return get(layout, indexed(layout, index, 2));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfChar layout, long index, char x) {
        set(layout, indexed(layout, index, 2), x);
    }

    @Inline
    @Override
    public short get(ValueLayout.OfShort layout, long offset) {
        Scalar value = (Scalar) layout;
        short bits = NativeMemory.getShort(readable(layout, value.alignment, offset, 2));
        return value.swapped ? Short.reverseBytes(bits) : bits;
    }

    @Inline
    @Override
    public void set(ValueLayout.OfShort layout, long offset, short x) {
        Scalar value = (Scalar) layout;
        short bits = value.swapped ? Short.reverseBytes(x) : x;
        NativeMemory.putShort(writable(layout, value.alignment, offset, 2), bits);
    }

    @Inline
    @Override
    public short getAtIndex(ValueLayout.OfShort layout, long index) {
        return get(layout, indexed(layout, index, 2));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfShort layout, long index, short x) {
        set(layout, indexed(layout, index, 2), x);
    }

    @Inline
    @Override
    public int get(ValueLayout.OfInt layout, long offset) {
        Scalar value = (Scalar) layout;
        int bits = NativeMemory.getInt(readable(layout, value.alignment, offset, 4));
        return value.swapped ? Integer.reverseBytes(bits) : bits;
    }

    @Inline
    @Override
    public void set(ValueLayout.OfInt layout, long offset, int x) {
        Scalar value = (Scalar) layout;
        int bits = value.swapped ? Integer.reverseBytes(x) : x;
        NativeMemory.putInt(writable(layout, value.alignment, offset, 4), bits);
    }

    @Inline
    @Override
    public int getAtIndex(ValueLayout.OfInt layout, long index) {
        return get(layout, indexed(layout, index, 4));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfInt layout, long index, int x) {
        set(layout, indexed(layout, index, 4), x);
    }

    @Inline
    @Override
    public long get(ValueLayout.OfLong layout, long offset) {
        Scalar value = (Scalar) layout;
        long bits = NativeMemory.getLong(readable(layout, value.alignment, offset, 8));
        return value.swapped ? Long.reverseBytes(bits) : bits;
    }

    @Inline
    @Override
    public void set(ValueLayout.OfLong layout, long offset, long x) {
        Scalar value = (Scalar) layout;
        long bits = value.swapped ? Long.reverseBytes(x) : x;
        NativeMemory.putLong(writable(layout, value.alignment, offset, 8), bits);
    }

    @Inline
    @Override
    public long getAtIndex(ValueLayout.OfLong layout, long index) {
        return get(layout, indexed(layout, index, 8));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfLong layout, long index, long x) {
        set(layout, indexed(layout, index, 8), x);
    }

    @Inline
    @Override
    public float get(ValueLayout.OfFloat layout, long offset) {
        Scalar value = (Scalar) layout;
        long at = readable(layout, value.alignment, offset, 4);
        if (value.swapped) {
            return Float.intBitsToFloat(Integer.reverseBytes(NativeMemory.getInt(at)));
        }
        return NativeMemory.getFloat(at);
    }

    @Inline
    @Override
    public void set(ValueLayout.OfFloat layout, long offset, float x) {
        Scalar value = (Scalar) layout;
        long at = writable(layout, value.alignment, offset, 4);
        if (value.swapped) {
            NativeMemory.putInt(at, Integer.reverseBytes(Float.floatToRawIntBits(x)));
        } else {
            NativeMemory.putFloat(at, x);
        }
    }

    @Inline
    @Override
    public float getAtIndex(ValueLayout.OfFloat layout, long index) {
        return get(layout, indexed(layout, index, 4));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfFloat layout, long index, float x) {
        set(layout, indexed(layout, index, 4), x);
    }

    @Inline
    @Override
    public double get(ValueLayout.OfDouble layout, long offset) {
        Scalar value = (Scalar) layout;
        long at = readable(layout, value.alignment, offset, 8);
        if (value.swapped) {
            return Double.longBitsToDouble(Long.reverseBytes(NativeMemory.getLong(at)));
        }
        return NativeMemory.getDouble(at);
    }

    @Inline
    @Override
    public void set(ValueLayout.OfDouble layout, long offset, double x) {
        Scalar value = (Scalar) layout;
        long at = writable(layout, value.alignment, offset, 8);
        if (value.swapped) {
            NativeMemory.putLong(at, Long.reverseBytes(Double.doubleToRawLongBits(x)));
        } else {
            NativeMemory.putDouble(at, x);
        }
    }

    @Inline
    @Override
    public double getAtIndex(ValueLayout.OfDouble layout, long index) {
        return get(layout, indexed(layout, index, 8));
    }

    @Inline
    @Override
    public void setAtIndex(ValueLayout.OfDouble layout, long index, double x) {
        set(layout, indexed(layout, index, 8), x);
    }

    @Inline
    @Override
    public MemorySegment get(AddressLayout layout, long offset) {
        Scalar.AddressValue value = (Scalar.AddressValue) layout;
        long bits = NativeMemory.getLong(readable(layout, value.alignment, offset, 8));
        return pointee(value, value.swapped ? Long.reverseBytes(bits) : bits);
    }

    @Inline
    @Override
    public void set(AddressLayout layout, long offset, MemorySegment x) {
        long bits = x.address();
        Scalar value = (Scalar) layout;
        if (value.swapped) {
            bits = Long.reverseBytes(bits);
        }
        NativeMemory.putLong(writable(layout, value.alignment, offset, 8), bits);
    }

    @Inline
    @Override
    public MemorySegment getAtIndex(AddressLayout layout, long index) {
        return get(layout, indexed(layout, index, 8));
    }

    @Inline
    @Override
    public void setAtIndex(AddressLayout layout, long index, MemorySegment x) {
        set(layout, indexed(layout, index, 8), x);
    }

    /** The address, to hand to C, which checks nothing: the segment must be usable now. */
    @Inline
    long argument() {
        lifetime.checkOpen();
        return base;
    }

    /** The address of a segment that a call passes to C. */
    @Inline
    public static long argument(MemorySegment segment) {
        return ((Region) segment).argument();
    }

    /** Keeps the segment's memory until {@link #release} after the call to C that uses it. */
    @Inline
    public static void acquire(MemorySegment segment) {
        ((Region) segment).lifetime.acquire();
    }

    @Inline
    public static void release(MemorySegment segment) {
        ((Region) segment).lifetime.release();
    }

    /** The segment for an address that C returned as a result of {@code layout}. */
    public static MemorySegment returned(AddressLayout layout, long address) {
        return pointee((Scalar.AddressValue) layout, address);
    }

    /** The segment for an address that was read: empty, or the size of what the layout says it points at. */
    private static MemorySegment pointee(Scalar.AddressValue layout, long address) {
        Shape target = layout.target;
        long size = 0;
        if (target != null) {
            if ((address & (target.alignment - 1)) != 0) {
                throw new IllegalArgumentException(
                        "Invalid alignment constraint for address: 0x" + Long.toHexString(address));
            }
            size = target.size;
        }
        return new Region(address, size, Lifetime.GLOBAL, false);
    }

    @Override
    public long address() {
        return base;
    }

    @Override
    public long byteSize() {
        return length;
    }

    @Override
    public MemorySegment.Scope scope() {
        return lifetime;
    }

    @Override
    public boolean isNative() {
        return true;
    }

    @Override
    public boolean isReadOnly() {
        return readOnly;
    }

    @Override
    public boolean isAccessibleBy(Thread thread) {
        return lifetime.admits(Objects.requireNonNull(thread));
    }

    @Override
    public MemorySegment asReadOnly() {
        return new Region(base, length, lifetime, true);
    }

    @Override
    public MemorySegment asSlice(long offset) {
        if (offset < 0 || offset > length) {
            throw outOfBounds(offset, 0);
        }
        return new Region(base + offset, length - offset, lifetime, readOnly);
    }

    @Override
    public MemorySegment asSlice(long offset, long newSize) {
        checkRange(offset, newSize);
        return new Region(base + offset, newSize, lifetime, readOnly);
    }

    @Override
    public MemorySegment asSlice(long offset, long newSize, long byteAlignment) {
        checkRange(offset, newSize);
        checkPowerOfTwo(byteAlignment);
        if (((base + offset) & (byteAlignment - 1)) != 0) {
            throw new IllegalArgumentException("Target offset incompatible with alignment constraints");
        }
        return new Region(base + offset, newSize, lifetime, readOnly);
    }

    @Override
    public MemorySegment asSlice(long offset, MemoryLayout layout) {
        return asSlice(offset, layout.byteSize(), layout.byteAlignment());
    }

    private void checkRange(long offset, long size) {
        if (offset < 0 || size < 0 || offset > length - size) {
            throw outOfBounds(offset, size);
        }
    }

    static void checkPowerOfTwo(long alignment) {
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("Invalid alignment constraint : " + alignment);
        }
    }

    private static void checkNewSize(long newSize) {
        if (newSize < 0) {
            throw new IllegalArgumentException("The provided newSize is negative: " + newSize);
        }
    }

    @Override
    public MemorySegment reinterpret(long newSize) {
        checkNewSize(newSize);
        return moved(newSize, lifetime, null);
    }

    @Override
    public MemorySegment reinterpret(Arena arena, Consumer<MemorySegment> cleanup) {
        return moved(length, (Lifetime) arena.scope(), cleanup);
    }

    @Override
    public MemorySegment reinterpret(long newSize, Arena arena, Consumer<MemorySegment> cleanup) {
        Lifetime to = (Lifetime) arena.scope();
        checkNewSize(newSize);
        return moved(newSize, to, cleanup);
    }

    /**
     * The same address under another size and lifetime. Only the new lifetime guards it, as the
     * documentation of this restricted method warns.
     */
    private MemorySegment moved(long newSize, Lifetime to, Consumer<MemorySegment> cleanup) {
        to.checkOpen();
        if (cleanup != null) {
            long address = base;
            to.onClose(() -> cleanup.accept(new Region(address, newSize, Lifetime.GLOBAL, false)));
        }
        return new Region(base, newSize, to, readOnly);
    }

    /** The bytes that end a string in {@code charset}. */
    public static int terminatorSize(Charset charset) {
        Objects.requireNonNull(charset);
        if (charset == StandardCharsets.UTF_8 || charset == StandardCharsets.ISO_8859_1
                || charset == StandardCharsets.US_ASCII) {
            return 1;
        }
        if (charset == StandardCharsets.UTF_16 || charset == StandardCharsets.UTF_16LE
                || charset == StandardCharsets.UTF_16BE) {
            return 2;
        }
        if (charset == StandardCharsets.UTF_32 || charset == StandardCharsets.UTF_32LE
                || charset == StandardCharsets.UTF_32BE) {
            return 4;
        }
        throw new IllegalArgumentException("Unsupported charset: " + charset.name());
    }

    @Override
    public String getString(long offset) {
        return getString(offset, StandardCharsets.UTF_8);
    }

    @Override
    public String getString(long offset, Charset charset) {
        int terminator = terminatorSize(charset);
        if (offset < 0 || offset > length) {
            throw outOfBounds(offset, length - offset);
        }
        lifetime.checkOpen();
        long end = offset;
        while (true) {
            if (end > length - terminator) {
                throw new IndexOutOfBoundsException("No null terminator found: " + this + " using region ["
                        + offset + ", " + length + ")");
            }
            long at = base + end;
            int unit = terminator == 1 ? NativeMemory.getByte(at)
                    : terminator == 2 ? NativeMemory.getShort(at) : NativeMemory.getInt(at);
            if (unit == 0) {
                break;
            }
            end += terminator;
        }
        if (end - offset > Integer.MAX_VALUE - 8) {
            throw new IllegalArgumentException("String is too large");
        }
        byte[] bytes = new byte[(int) (end - offset)];
        // The allocation above comes between the check and the copy, so check again.
        lifetime.checkOpen();
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = NativeMemory.getByte(base + offset + i);
        }
        return new String(bytes, charset);
    }

    @Override
    public void setString(long offset, String str) {
        setString(offset, str, StandardCharsets.UTF_8);
    }

    @Override
    public void setString(long offset, String str, Charset charset) {
        int terminator = terminatorSize(charset);
        writeString(offset, str.getBytes(charset), terminator);
    }

    /**
     * Writes {@code bytes} and then {@code terminator} zero bytes. A JVM has written the string
     * when it finds that the terminator does not fit, so this does too.
     */
    public void writeString(long offset, byte[] bytes, int terminator) {
        checkStore(offset, bytes.length);
        for (int i = 0; i < bytes.length; i++) {
            NativeMemory.putByte(base + offset + i, bytes[i]);
        }
        long after = offset + bytes.length;
        checkStore(after, terminator);
        for (int i = 0; i < terminator; i++) {
            NativeMemory.putByte(base + after + i, (byte) 0);
        }
    }

    /** Checks that {@code size} bytes at {@code offset} may be written. */
    private void checkStore(long offset, long size) {
        if (readOnly) {
            throw unwritable();
        }
        checkRange(offset, size);
        lifetime.checkOpen();
    }

    /**
     * Allocates room for {@code count} elements of {@code size} bytes, which the caller then
     * writes one by one.
     */
    public static MemorySegment forElements(
            SegmentAllocator allocator, ValueLayout layout, long size, int count) {
        if (layout.byteAlignment() > size) {
            throw new IllegalArgumentException("Destination layout alignment greater than its size");
        }
        MemorySegment segment = allocator.allocate(layout, count);
        // All of them must fit before the first one is written.
        ((Region) segment).checkStore(0, size * count);
        return segment;
    }

    // The methods below move many bytes with one check of each range. A check that fails
    // changes nothing, and which of two failures is reported is what a JVM reports, so the
    // order differs between them. The runtime calls that move the bytes run no Java code and
    // switch no task, so what was checked still holds when the last byte is moved.

    @Override
    public MemorySegment fill(byte value) {
        if (readOnly) {
            throw unwritable();
        }
        lifetime.checkOpen();
        NativeMemory.fill(base, length, value);
        return this;
    }

    @Override
    public MemorySegment copyFrom(MemorySegment source) {
        copy(source, 0, this, 0, source.byteSize());
        return this;
    }

    /**
     * {@code MemorySegment.copy} of {@code bytes} bytes. A copy of no bytes asks neither
     * segment whether it is open.
     */
    public static void copy(
            MemorySegment source, long sourceOffset, MemorySegment target, long targetOffset, long bytes) {
        if (bytes < 0) {
            throw negative("size", bytes);
        }
        Region from = (Region) source;
        from.checkRange(sourceOffset, bytes);
        Region to = (Region) target;
        if (to.readOnly) {
            throw unwritable();
        }
        to.checkRange(targetOffset, bytes);
        if (bytes != 0) {
            from.lifetime.checkOpen();
            to.lifetime.checkOpen();
            NativeMemory.copy(from.base + sourceOffset, to.base + targetOffset, bytes, 1);
        }
    }

    /**
     * {@code MemorySegment.copy} of {@code count} elements between segments. The byte size is the
     * product in a {@code long}, which wraps as on a JVM, and it is that wrapped size that is
     * checked and then copied.
     */
    public static void copy(MemorySegment source, ValueLayout sourceLayout, long sourceOffset,
            MemorySegment target, ValueLayout targetLayout, long targetOffset, long count) {
        Region from = (Region) Objects.requireNonNull(source);
        Region to = (Region) Objects.requireNonNull(target);
        Scalar in = (Scalar) Objects.requireNonNull(sourceLayout);
        Scalar out = (Scalar) Objects.requireNonNull(targetLayout);
        if (count < 0) {
            throw negative("elementCount", count);
        }
        if (in.size != out.size) {
            throw new IllegalArgumentException("Source and destination layouts must have same size");
        }
        checkElement(in, "Source");
        checkElement(out, "Destination");
        from.checkStart(in, sourceOffset, "Source");
        to.checkStart(out, targetOffset, "Destination");
        long bytes = count * in.size;
        from.checkRange(sourceOffset, bytes);
        if (to.readOnly) {
            throw unwritable();
        }
        to.checkRange(targetOffset, bytes);
        from.lifetime.checkOpen();
        to.lifetime.checkOpen();
        int unit = in.swapped == out.swapped ? 1 : (int) in.size;
        NativeMemory.copy(from.base + sourceOffset, to.base + targetOffset, bytes, unit);
    }

    /** {@code MemorySegment.copy} from a segment into an array. */
    public static void copy(MemorySegment source, ValueLayout sourceLayout, long sourceOffset,
            Object array, int index, int count) {
        Region from = (Region) Objects.requireNonNull(source);
        Scalar layout = (Scalar) Objects.requireNonNull(sourceLayout);
        Objects.requireNonNull(array);
        if (count < 0) {
            throw negative("elementCount", count);
        }
        int length = arrayLength(array, layout);
        checkElement(layout, "Source");
        from.checkStart(layout, sourceOffset, "Source");
        from.checkRange(sourceOffset, count * layout.size);
        Objects.checkFromIndexSize(index, count, length);
        from.lifetime.checkOpen();
        NativeMemory.copyToArray(from.base + sourceOffset, array, index, count, layout.swapped);
    }

    /** {@code MemorySegment.copy} from an array into a segment. */
    public static void copy(Object array, int index, MemorySegment target, ValueLayout targetLayout,
            long targetOffset, int count) {
        Objects.requireNonNull(array);
        Region to = (Region) Objects.requireNonNull(target);
        Scalar layout = (Scalar) Objects.requireNonNull(targetLayout);
        int length = arrayLength(array, layout);
        Objects.checkFromIndexSize(index, count, length);
        checkElement(layout, "Destination");
        to.checkStart(layout, targetOffset, "Destination");
        if (to.readOnly) {
            throw unwritable();
        }
        to.checkRange(targetOffset, count * layout.size);
        to.lifetime.checkOpen();
        NativeMemory.copyFromArray(array, index, to.base + targetOffset, count, layout.swapped);
    }

    /**
     * The length of {@code array}, which must be of a type a segment copies to and from, and
     * that of {@code layout}. The types are compared by the layout's letter, because a class
     * literal of a primitive type looks its class object up in a table here. The runtime is
     * asked for the array's type once, where a chain of {@code instanceof} tests would make a
     * runtime call for each type it passes over.
     */
    private static int arrayLength(Object array, Scalar layout) {
        char letter = switch (NativeMemory.primitiveElement(array)) {
            case 'B' -> 'b';
            case 'C' -> 'c';
            case 'S' -> 's';
            case 'I' -> 'i';
            case 'F' -> 'f';
            case 'J' -> 'j';
            case 'D' -> 'd';
            default -> throw new IllegalArgumentException(
                    "Not a supported array class: " + Classes.simpleNameOf(array));
        };
        if (layout.letter() != letter) {
            throw new IllegalArgumentException("Incompatible value layout: " + layout);
        }
        return NativeMemory.arrayLength(array);
    }

    /** Elements stand one after another, so none may ask for more alignment than its size. */
    private static void checkElement(Scalar layout, String side) {
        if (layout.alignment > layout.size) {
            throw new IllegalArgumentException(side + " layout alignment greater than its size");
        }
    }

    /** Checks that the first element of a bulk copy is aligned, which makes them all. */
    private void checkStart(Scalar layout, long offset, String side) {
        if (((base + offset) & (layout.alignment - 1)) != 0) {
            throw new IllegalArgumentException(side + " segment incompatible with alignment constraints");
        }
    }

    @Override
    public long mismatch(MemorySegment other) {
        return mismatch(this, 0, length, other, 0, other.byteSize());
    }

    /**
     * {@code MemorySegment.mismatch} of two ranges. When either is empty there is no byte to
     * compare, and neither segment is asked whether it is open.
     */
    public static long mismatch(MemorySegment source, long sourceFrom, long sourceTo,
            MemorySegment target, long targetFrom, long targetTo) {
        Region first = (Region) Objects.requireNonNull(source);
        Region second = (Region) Objects.requireNonNull(target);
        long firstLength = first.lengthBetween(sourceFrom, sourceTo);
        long secondLength = second.lengthBetween(targetFrom, targetTo);
        long common = Math.min(firstLength, secondLength);
        if (common != 0) {
            first.lifetime.checkOpen();
            second.lifetime.checkOpen();
            long at = NativeMemory.mismatch(first.base + sourceFrom, second.base + targetFrom, common);
            if (at >= 0) {
                return at;
            }
        }
        return firstLength == secondLength ? -1 : common;
    }

    private long lengthBetween(long from, long to) {
        if (from < 0 || to < from || to > length) {
            throw outOfBounds(from, to - from);
        }
        return to - from;
    }

    @Override
    public byte[] toArray(ValueLayout.OfByte layout) {
        byte[] array = new byte[elementCount(layout, "byte")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public short[] toArray(ValueLayout.OfShort layout) {
        short[] array = new short[elementCount(layout, "short")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public char[] toArray(ValueLayout.OfChar layout) {
        char[] array = new char[elementCount(layout, "char")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public int[] toArray(ValueLayout.OfInt layout) {
        int[] array = new int[elementCount(layout, "int")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public float[] toArray(ValueLayout.OfFloat layout) {
        float[] array = new float[elementCount(layout, "float")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public long[] toArray(ValueLayout.OfLong layout) {
        long[] array = new long[elementCount(layout, "long")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    @Override
    public double[] toArray(ValueLayout.OfDouble layout) {
        double[] array = new double[elementCount(layout, "double")];
        copy(this, layout, 0, array, 0, array.length);
        return array;
    }

    /**
     * How many elements of {@code layout} make up this segment, for an array of them. The array
     * is made before the copy checks alignment, thread and lifetime, so a JVM reports a lack of
     * memory before those.
     */
    private int elementCount(ValueLayout layout, String type) {
        long size = layout.byteSize();
        if (length % size != 0) {
            throw new IllegalStateException("Segment size is not a multiple of " + size + ". Size: " + length);
        }
        long count = length / size;
        // The longest array a JVM lets a segment become.
        if (count > Integer.MAX_VALUE - 8) {
            throw new IllegalStateException(
                    "Segment is too large to wrap as " + type + "[]. Size: " + length);
        }
        return (int) count;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Region region && region.base == base;
    }

    /**
     * Made from the address alone, which is all {@link #equals} compares, and with no check of
     * thread or lifetime. Addresses often differ only above their lowest bits, and a hash table
     * picks a bucket by the low bits of the hash. So the address is multiplied by an odd number
     * near 2^64 divided by the golden ratio, and the hash is taken from the upper half of the
     * product: a bit there depends on every address bit at or below its own position.
     */
    @Override
    public int hashCode() {
        return (int) ((base * 0x9E3779B97F4A7C15L) >>> 32);
    }

    @Override
    public String toString() {
        return "MemorySegment{ kind: native, address: 0x" + Long.toHexString(base) + ", byteSize: " + length + " }";
    }
}
