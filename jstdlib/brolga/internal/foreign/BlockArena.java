package brolga.internal.foreign;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/** An arena whose segments are each a block of their own, under one lifetime. */
public final class BlockArena implements Arena {
    public static final BlockArena GLOBAL = new BlockArena(Lifetime.GLOBAL);

    /** What every block is aligned to anyway. */
    private static final long BLOCK_ALIGNMENT = 8;

    private final Lifetime lifetime;

    private BlockArena(Lifetime lifetime) {
        this.lifetime = lifetime;
    }

    public static Arena confined() {
        return new BlockArena(new Lifetime(Thread.currentThread(), true));
    }

    public static Arena shared() {
        return new BlockArena(new Lifetime(null, true));
    }

    @Override
    public MemorySegment allocate(long byteSize, long byteAlignment) {
        if (byteSize < 0) {
            throw new IllegalArgumentException("The provided allocation size is negative: " + byteSize);
        }
        Region.checkPowerOfTwo(byteAlignment);
        lifetime.checkOpen();
        // A segment of no bytes still has an address of its own.
        long rounded = (Math.max(byteSize, 1) + 7) & -8;
        // The size a JVM names when it refuses: rounded to 8, plus room to align beyond 16.
        long reported = rounded + Math.max(byteAlignment - 16, 0);
        if (rounded < 0 || reported < 0) {
            throw new OutOfMemoryError();
        }
        long bytes = byteAlignment > BLOCK_ALIGNMENT ? rounded + byteAlignment : rounded;
        // A sum past Long.MAX_VALUE is negative, which the allocator refuses.
        long block = lifetime.allocate(bytes, reported);
        long start = (block + byteAlignment - 1) & -byteAlignment;
        return new Region(start, byteSize, lifetime, false);
    }

    @Override
    public MemorySegment.Scope scope() {
        return lifetime;
    }

    @Override
    public void close() {
        lifetime.close();
    }
}
