package java.lang.foreign;

import brolga.internal.foreign.Region;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Something that hands out segments. */
@FunctionalInterface
public interface SegmentAllocator {
    MemorySegment allocate(long byteSize, long byteAlignment);

    default MemorySegment allocate(long byteSize) {
        return allocate(byteSize, 1);
    }

    default MemorySegment allocate(MemoryLayout layout) {
        return allocate(layout.byteSize(), layout.byteAlignment());
    }

    default MemorySegment allocate(MemoryLayout elementLayout, long count) {
        Objects.requireNonNull(elementLayout);
        if (count < 0) {
            throw new IllegalArgumentException("Negative array size");
        }
        return allocate(MemoryLayout.sequenceLayout(count, elementLayout));
    }

    default MemorySegment allocateFrom(String str) {
        return allocateFrom(str, StandardCharsets.UTF_8);
    }

    default MemorySegment allocateFrom(String str, Charset charset) {
        Objects.requireNonNull(str);
        int terminator = Region.terminatorSize(charset);
        byte[] bytes = str.getBytes(charset);
        MemorySegment segment = allocate((long) bytes.length + terminator);
        ((Region) segment).writeString(0, bytes, terminator);
        return segment;
    }

    // The API documentation's "Implementation Requirements" give this method as equivalent to
    // these statements, the two null checks in this order. On a JVM, neither null reaches even an
    // overriding allocate(MemoryLayout) (tests/probes/AllocateFromAddress.java).
    default MemorySegment allocateFrom(AddressLayout layout, MemorySegment value) {
        Objects.requireNonNull(value);
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfByte layout, byte value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfByte elementLayout, byte... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 1, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfChar layout, char value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfChar elementLayout, char... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 2, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfShort layout, short value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfShort elementLayout, short... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 2, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfInt layout, int value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfInt elementLayout, int... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 4, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfLong layout, long value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfLong elementLayout, long... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 8, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfFloat layout, float value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfFloat elementLayout, float... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 4, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfDouble layout, double value) {
        MemorySegment segment = allocate(Objects.requireNonNull(layout));
        segment.set(layout, 0, value);
        return segment;
    }

    default MemorySegment allocateFrom(ValueLayout.OfDouble elementLayout, double... elements) {
        MemorySegment segment = Region.forElements(this, elementLayout, 8, elements.length);
        for (int i = 0; i < elements.length; i++) {
            segment.setAtIndex(elementLayout, i, elements[i]);
        }
        return segment;
    }
}
