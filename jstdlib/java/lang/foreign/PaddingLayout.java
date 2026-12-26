package java.lang.foreign;

/** Bytes that hold nothing. */
public interface PaddingLayout extends MemoryLayout {
    @Override
    PaddingLayout withName(String name);

    @Override
    PaddingLayout withoutName();

    @Override
    PaddingLayout withByteAlignment(long byteAlignment);
}
