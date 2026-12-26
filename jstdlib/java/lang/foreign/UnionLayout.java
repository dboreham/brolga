package java.lang.foreign;

/** Member layouts that all start at offset 0. */
public interface UnionLayout extends GroupLayout {
    @Override
    UnionLayout withName(String name);

    @Override
    UnionLayout withoutName();

    @Override
    UnionLayout withByteAlignment(long byteAlignment);
}
