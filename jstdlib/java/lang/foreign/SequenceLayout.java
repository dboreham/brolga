package java.lang.foreign;

/** A layout that repeats one element layout. */
public interface SequenceLayout extends MemoryLayout {
    MemoryLayout elementLayout();

    long elementCount();

    SequenceLayout withElementCount(long elementCount);

    SequenceLayout reshape(long... elementCounts);

    SequenceLayout flatten();

    @Override
    SequenceLayout withName(String name);

    @Override
    SequenceLayout withoutName();

    @Override
    SequenceLayout withByteAlignment(long byteAlignment);
}
