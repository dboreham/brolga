package java.lang.foreign;

import brolga.internal.foreign.BlockArena;

/** Allocates segments that all live until the arena is closed. */
public interface Arena extends AutoCloseable, SegmentAllocator {
    static Arena global() {
        return BlockArena.GLOBAL;
    }

    static Arena ofConfined() {
        return BlockArena.confined();
    }

    static Arena ofShared() {
        return BlockArena.shared();
    }

    @Override
    MemorySegment allocate(long byteSize, long byteAlignment);

    MemorySegment.Scope scope();

    @Override
    void close();
}
