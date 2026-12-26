package brolga.internal.foreign;

import java.lang.foreign.PaddingLayout;

/** Bytes that hold nothing. */
public final class Padding extends Shape implements PaddingLayout {
    private Padding(long size, long alignment, String name) {
        super(size, alignment, name);
    }

    public static PaddingLayout of(long size) {
        if (size <= 0) {
            throw new IllegalArgumentException("Invalid byte size: " + size);
        }
        return new Padding(size, 1, null);
    }

    @Override
    Shape with(String name, long alignment) {
        return new Padding(size, alignment, name);
    }

    /** A JVM never writes the alignment of padding. */
    @Override
    long naturalAlignment() {
        return alignment;
    }

    @Override
    String body() {
        return "x" + size;
    }

    @Override
    boolean sameContents(Shape other) {
        return true;
    }

    @Override
    public Padding withName(String name) {
        return (Padding) super.withName(name);
    }

    @Override
    public Padding withoutName() {
        return (Padding) super.withoutName();
    }

    @Override
    public Padding withByteAlignment(long byteAlignment) {
        return (Padding) super.withByteAlignment(byteAlignment);
    }
}
