package brolga.internal.foreign;

import java.lang.foreign.AddressLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.Optional;

/**
 * The layout of one value: its carrier and byte order besides size and alignment. There is a class
 * for each interface that a program can test for.
 */
public abstract class Scalar extends Shape implements ValueLayout {
    private final Class<?> carrier;
    /** Whether the bytes are in the other order than the machine's. */
    final boolean swapped;

    Scalar(Class<?> carrier, String name, long alignment, boolean swapped) {
        super(sizeOf(carrier), alignment, name);
        this.carrier = carrier;
        this.swapped = swapped;
    }

    private static long sizeOf(Class<?> carrier) {
        if (carrier == boolean.class || carrier == byte.class) {
            return 1;
        }
        if (carrier == char.class || carrier == short.class) {
            return 2;
        }
        return carrier == int.class || carrier == float.class ? 4 : 8;
    }

    abstract Scalar copy(String name, long alignment, boolean swapped);

    abstract char letter();

    @Override
    final Shape with(String name, long alignment) {
        return copy(name, alignment, swapped);
    }

    @Override
    final long naturalAlignment() {
        return size;
    }

    @Override
    String body() {
        char letter = letter();
        if (order() == ByteOrder.BIG_ENDIAN) {
            letter = Character.toUpperCase(letter);
        }
        return letter + "" + size;
    }

    @Override
    boolean sameContents(Shape other) {
        return ((Scalar) other).swapped == swapped;
    }

    @Override
    public final Class<?> carrier() {
        return carrier;
    }

    @Override
    public final ByteOrder order() {
        if (!swapped) {
            return ByteOrder.nativeOrder();
        }
        return ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
    }

    @Override
    public Scalar withName(String name) {
        return (Scalar) super.withName(name);
    }

    @Override
    public Scalar withoutName() {
        return (Scalar) super.withoutName();
    }

    @Override
    public Scalar withByteAlignment(long byteAlignment) {
        return (Scalar) super.withByteAlignment(byteAlignment);
    }

    @Override
    public Scalar withOrder(ByteOrder order) {
        return copy(nameOrNull(), alignment, Objects.requireNonNull(order) != ByteOrder.nativeOrder());
    }

    public static final class BooleanValue extends Scalar implements ValueLayout.OfBoolean {
        public BooleanValue(String name, long alignment, boolean swapped) {
            super(boolean.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new BooleanValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'z';
        }

        @Override
        public BooleanValue withName(String name) {
            return (BooleanValue) super.withName(name);
        }

        @Override
        public BooleanValue withoutName() {
            return (BooleanValue) super.withoutName();
        }

        @Override
        public BooleanValue withByteAlignment(long byteAlignment) {
            return (BooleanValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public BooleanValue withOrder(ByteOrder order) {
            return (BooleanValue) super.withOrder(order);
        }
    }

    public static final class ByteValue extends Scalar implements ValueLayout.OfByte {
        public ByteValue(String name, long alignment, boolean swapped) {
            super(byte.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new ByteValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'b';
        }

        @Override
        public ByteValue withName(String name) {
            return (ByteValue) super.withName(name);
        }

        @Override
        public ByteValue withoutName() {
            return (ByteValue) super.withoutName();
        }

        @Override
        public ByteValue withByteAlignment(long byteAlignment) {
            return (ByteValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public ByteValue withOrder(ByteOrder order) {
            return (ByteValue) super.withOrder(order);
        }
    }

    public static final class CharValue extends Scalar implements ValueLayout.OfChar {
        public CharValue(String name, long alignment, boolean swapped) {
            super(char.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new CharValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'c';
        }

        @Override
        public CharValue withName(String name) {
            return (CharValue) super.withName(name);
        }

        @Override
        public CharValue withoutName() {
            return (CharValue) super.withoutName();
        }

        @Override
        public CharValue withByteAlignment(long byteAlignment) {
            return (CharValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public CharValue withOrder(ByteOrder order) {
            return (CharValue) super.withOrder(order);
        }
    }

    public static final class ShortValue extends Scalar implements ValueLayout.OfShort {
        public ShortValue(String name, long alignment, boolean swapped) {
            super(short.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new ShortValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 's';
        }

        @Override
        public ShortValue withName(String name) {
            return (ShortValue) super.withName(name);
        }

        @Override
        public ShortValue withoutName() {
            return (ShortValue) super.withoutName();
        }

        @Override
        public ShortValue withByteAlignment(long byteAlignment) {
            return (ShortValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public ShortValue withOrder(ByteOrder order) {
            return (ShortValue) super.withOrder(order);
        }
    }

    public static final class IntValue extends Scalar implements ValueLayout.OfInt {
        public IntValue(String name, long alignment, boolean swapped) {
            super(int.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new IntValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'i';
        }

        @Override
        public IntValue withName(String name) {
            return (IntValue) super.withName(name);
        }

        @Override
        public IntValue withoutName() {
            return (IntValue) super.withoutName();
        }

        @Override
        public IntValue withByteAlignment(long byteAlignment) {
            return (IntValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public IntValue withOrder(ByteOrder order) {
            return (IntValue) super.withOrder(order);
        }
    }

    public static final class LongValue extends Scalar implements ValueLayout.OfLong {
        public LongValue(String name, long alignment, boolean swapped) {
            super(long.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new LongValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'j';
        }

        @Override
        public LongValue withName(String name) {
            return (LongValue) super.withName(name);
        }

        @Override
        public LongValue withoutName() {
            return (LongValue) super.withoutName();
        }

        @Override
        public LongValue withByteAlignment(long byteAlignment) {
            return (LongValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public LongValue withOrder(ByteOrder order) {
            return (LongValue) super.withOrder(order);
        }
    }

    public static final class FloatValue extends Scalar implements ValueLayout.OfFloat {
        public FloatValue(String name, long alignment, boolean swapped) {
            super(float.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new FloatValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'f';
        }

        @Override
        public FloatValue withName(String name) {
            return (FloatValue) super.withName(name);
        }

        @Override
        public FloatValue withoutName() {
            return (FloatValue) super.withoutName();
        }

        @Override
        public FloatValue withByteAlignment(long byteAlignment) {
            return (FloatValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public FloatValue withOrder(ByteOrder order) {
            return (FloatValue) super.withOrder(order);
        }
    }

    public static final class DoubleValue extends Scalar implements ValueLayout.OfDouble {
        public DoubleValue(String name, long alignment, boolean swapped) {
            super(double.class, name, alignment, swapped);
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new DoubleValue(name, alignment, swapped);
        }

        @Override
        char letter() {
            return 'd';
        }

        @Override
        public DoubleValue withName(String name) {
            return (DoubleValue) super.withName(name);
        }

        @Override
        public DoubleValue withoutName() {
            return (DoubleValue) super.withoutName();
        }

        @Override
        public DoubleValue withByteAlignment(long byteAlignment) {
            return (DoubleValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public DoubleValue withOrder(ByteOrder order) {
            return (DoubleValue) super.withOrder(order);
        }
    }

    public static final class AddressValue extends Scalar implements AddressLayout {
        /** What the address points at, or null if the layout does not say. */
        final Shape target;

        public AddressValue(String name, long alignment, boolean swapped, Shape target) {
            super(MemorySegment.class, name, alignment, swapped);
            this.target = target;
        }

        @Override
        Scalar copy(String name, long alignment, boolean swapped) {
            return new AddressValue(name, alignment, swapped, target);
        }

        @Override
        char letter() {
            return 'a';
        }

        @Override
        String suffix() {
            return target == null ? "" : ":" + target;
        }

        @Override
        boolean sameContents(Shape other) {
            return super.sameContents(other) && Objects.equals(((AddressValue) other).target, target);
        }

        @Override
        public Optional<MemoryLayout> targetLayout() {
            return Optional.ofNullable(target);
        }

        @Override
        public AddressValue withTargetLayout(MemoryLayout layout) {
            return new AddressValue(nameOrNull(), alignment, swapped, (Shape) Objects.requireNonNull(layout));
        }

        @Override
        public AddressValue withoutTargetLayout() {
            return new AddressValue(nameOrNull(), alignment, swapped, null);
        }

        @Override
        public AddressValue withName(String name) {
            return (AddressValue) super.withName(name);
        }

        @Override
        public AddressValue withoutName() {
            return (AddressValue) super.withoutName();
        }

        @Override
        public AddressValue withByteAlignment(long byteAlignment) {
            return (AddressValue) super.withByteAlignment(byteAlignment);
        }

        @Override
        public AddressValue withOrder(ByteOrder order) {
            return (AddressValue) super.withOrder(order);
        }
    }
}
