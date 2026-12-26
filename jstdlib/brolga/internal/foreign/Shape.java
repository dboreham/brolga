package brolga.internal.foreign;

import java.lang.foreign.MemoryLayout;
import java.util.Objects;
import java.util.Optional;

/**
 * What every layout has: a size, an alignment and perhaps a name. Layouts never change, so each
 * {@code with} method makes a copy.
 */
public abstract class Shape implements MemoryLayout {
    final long size;
    final long alignment;
    private final String name;

    Shape(long size, long alignment, String name) {
        this.size = size;
        this.alignment = alignment;
        this.name = name;
    }

    /** A copy with this name and alignment. */
    abstract Shape with(String name, long alignment);

    /** The alignment a layout has when none was asked for. */
    abstract long naturalAlignment();

    /** The text of the layout without its name and alignment. */
    abstract String body();

    /** Whether {@code other}, of this class, holds the same things. */
    abstract boolean sameContents(Shape other);

    @Override
    public final long byteSize() {
        return size;
    }

    @Override
    public final long byteAlignment() {
        return alignment;
    }

    @Override
    public final Optional<String> name() {
        return Optional.ofNullable(name);
    }

    final String nameOrNull() {
        return name;
    }

    @Override
    public Shape withName(String name) {
        return with(Objects.requireNonNull(name), alignment);
    }

    @Override
    public Shape withoutName() {
        return with(null, alignment);
    }

    @Override
    public Shape withByteAlignment(long byteAlignment) {
        if (!isPowerOfTwo(byteAlignment)) {
            throw new IllegalArgumentException("Invalid alignment: " + byteAlignment);
        }
        return with(name, byteAlignment);
    }

    static boolean isPowerOfTwo(long value) {
        return value > 0 && (value & (value - 1)) == 0;
    }

    @Override
    public long byteOffset(PathElement... elements) {
        long[] offset = new long[1];
        Step.follow(this, elements, true, offset);
        return offset[0];
    }

    @Override
    public MemoryLayout select(PathElement... elements) {
        return Step.follow(this, elements, false, new long[1]);
    }

    @Override
    public final boolean equals(Object other) {
        return other == this || other != null && other.getClass() == getClass()
                && ((Shape) other).size == size && ((Shape) other).alignment == alignment
                && Objects.equals(((Shape) other).name, name) && sameContents((Shape) other);
    }

    @Override
    public int hashCode() {
        return Objects.hash(size, alignment, name);
    }

    @Override
    public final String toString() {
        String text = body();
        if (name != null) {
            text = text + "(" + name + ")";
        }
        if (alignment != naturalAlignment()) {
            text = alignment + "%" + text;
        }
        return text + suffix();
    }

    /** What follows the name. */
    String suffix() {
        return "";
    }
}
