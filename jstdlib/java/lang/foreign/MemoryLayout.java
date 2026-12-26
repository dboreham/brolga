package java.lang.foreign;

import brolga.internal.foreign.Group;
import brolga.internal.foreign.Padding;
import brolga.internal.foreign.Repeated;
import brolga.internal.foreign.Step;
import java.util.Optional;

/** What a stretch of memory holds. */
public interface MemoryLayout {
    long byteSize();

    long byteAlignment();

    Optional<String> name();

    MemoryLayout withName(String name);

    MemoryLayout withoutName();

    MemoryLayout withByteAlignment(long byteAlignment);

    long byteOffset(PathElement... elements);

    MemoryLayout select(PathElement... elements);

    @Override
    boolean equals(Object other);

    @Override
    int hashCode();

    @Override
    String toString();

    static PaddingLayout paddingLayout(long byteSize) {
        return Padding.of(byteSize);
    }

    static SequenceLayout sequenceLayout(long elementCount, MemoryLayout elementLayout) {
        return Repeated.of(elementCount, elementLayout);
    }

    static StructLayout structLayout(MemoryLayout... elements) {
        return Group.struct(elements);
    }

    static UnionLayout unionLayout(MemoryLayout... elements) {
        return Group.union(elements);
    }

    /** One step of a path from a layout to a layout inside it. */
    interface PathElement {
        static PathElement groupElement(String name) {
            return Step.member(name);
        }

        static PathElement groupElement(long index) {
            return Step.member(index);
        }

        static PathElement sequenceElement() {
            return Step.anyElement();
        }

        static PathElement sequenceElement(long index) {
            return Step.element(index);
        }

        static PathElement sequenceElement(long start, long step) {
            return Step.elements(start, step);
        }

        static PathElement dereferenceElement() {
            return Step.dereference();
        }
    }
}
