package java.lang.foreign;

import brolga.internal.foreign.Scalar;
import java.nio.ByteOrder;

/** The layout of one primitive value or address. */
public interface ValueLayout extends MemoryLayout {
    AddressLayout ADDRESS = new Scalar.AddressValue(null, 8, false, null);
    AddressLayout ADDRESS_UNALIGNED = new Scalar.AddressValue(null, 1, false, null);
    OfBoolean JAVA_BOOLEAN = new Scalar.BooleanValue(null, 1, false);
    OfByte JAVA_BYTE = new Scalar.ByteValue(null, 1, false);
    OfChar JAVA_CHAR = new Scalar.CharValue(null, 2, false);
    OfChar JAVA_CHAR_UNALIGNED = new Scalar.CharValue(null, 1, false);
    OfShort JAVA_SHORT = new Scalar.ShortValue(null, 2, false);
    OfShort JAVA_SHORT_UNALIGNED = new Scalar.ShortValue(null, 1, false);
    OfInt JAVA_INT = new Scalar.IntValue(null, 4, false);
    OfInt JAVA_INT_UNALIGNED = new Scalar.IntValue(null, 1, false);
    OfLong JAVA_LONG = new Scalar.LongValue(null, 8, false);
    OfLong JAVA_LONG_UNALIGNED = new Scalar.LongValue(null, 1, false);
    OfFloat JAVA_FLOAT = new Scalar.FloatValue(null, 4, false);
    OfFloat JAVA_FLOAT_UNALIGNED = new Scalar.FloatValue(null, 1, false);
    OfDouble JAVA_DOUBLE = new Scalar.DoubleValue(null, 8, false);
    OfDouble JAVA_DOUBLE_UNALIGNED = new Scalar.DoubleValue(null, 1, false);

    ByteOrder order();

    ValueLayout withOrder(ByteOrder order);

    Class<?> carrier();

    @Override
    ValueLayout withName(String name);

    @Override
    ValueLayout withoutName();

    @Override
    ValueLayout withByteAlignment(long byteAlignment);

    interface OfBoolean extends ValueLayout {
        @Override
        OfBoolean withName(String name);

        @Override
        OfBoolean withoutName();

        @Override
        OfBoolean withByteAlignment(long byteAlignment);

        @Override
        OfBoolean withOrder(ByteOrder order);
    }

    interface OfByte extends ValueLayout {
        @Override
        OfByte withName(String name);

        @Override
        OfByte withoutName();

        @Override
        OfByte withByteAlignment(long byteAlignment);

        @Override
        OfByte withOrder(ByteOrder order);
    }

    interface OfChar extends ValueLayout {
        @Override
        OfChar withName(String name);

        @Override
        OfChar withoutName();

        @Override
        OfChar withByteAlignment(long byteAlignment);

        @Override
        OfChar withOrder(ByteOrder order);
    }

    interface OfShort extends ValueLayout {
        @Override
        OfShort withName(String name);

        @Override
        OfShort withoutName();

        @Override
        OfShort withByteAlignment(long byteAlignment);

        @Override
        OfShort withOrder(ByteOrder order);
    }

    interface OfInt extends ValueLayout {
        @Override
        OfInt withName(String name);

        @Override
        OfInt withoutName();

        @Override
        OfInt withByteAlignment(long byteAlignment);

        @Override
        OfInt withOrder(ByteOrder order);
    }

    interface OfLong extends ValueLayout {
        @Override
        OfLong withName(String name);

        @Override
        OfLong withoutName();

        @Override
        OfLong withByteAlignment(long byteAlignment);

        @Override
        OfLong withOrder(ByteOrder order);
    }

    interface OfFloat extends ValueLayout {
        @Override
        OfFloat withName(String name);

        @Override
        OfFloat withoutName();

        @Override
        OfFloat withByteAlignment(long byteAlignment);

        @Override
        OfFloat withOrder(ByteOrder order);
    }

    interface OfDouble extends ValueLayout {
        @Override
        OfDouble withName(String name);

        @Override
        OfDouble withoutName();

        @Override
        OfDouble withByteAlignment(long byteAlignment);

        @Override
        OfDouble withOrder(ByteOrder order);
    }
}
