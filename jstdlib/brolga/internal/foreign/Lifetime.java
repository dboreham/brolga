package brolga.internal.foreign;

import brolga.internal.Inline;
import brolga.internal.NativeMemory;
import brolga.internal.ShutdownHooks;
import brolga.internal.Threads;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;

/**
 * How long segments stay usable and which thread may use them. It owns the blocks and cleanup
 * actions that end with it.
 *
 * <p>Nothing that runs between {@link #checkOpen()} and the load, store or call to C it guards may
 * run Java code of the program, so the check still holds at the access. A callback from C does
 * run Java code during the call, so a program that makes callbacks acquires the lifetimes a call
 * uses.
 */
public final class Lifetime implements MemorySegment.Scope {
    public static final Lifetime GLOBAL = new Lifetime(null, false);

    /** The only thread that may use what this lifetime covers, or null for every thread. */
    private final Thread owner;
    /** The shutdown hook that was running when this lifetime began, or null outside one. */
    private final Thread hook;
    private final boolean closable;
    private boolean closed;
    /** How many calls to C that run are using what this lifetime covers. */
    private int acquired;
    private long[] blocks;
    private int blockCount;
    private ArrayList<Runnable> cleanups;

    public Lifetime(Thread owner, boolean closable) {
        this.owner = owner;
        this.hook = ShutdownHooks.running;
        this.closable = closable;
    }

    @Override
    public boolean isAlive() {
        return !closed;
    }

    boolean admits(Thread thread) {
        return owner == null || owner == thread;
    }

    /**
     * Throws unless the running thread is the owner, or there is none. In a program without tasks
     * the threads are "main" and the shutdown hooks, one of which runs at a time, so comparing the
     * running hook tells them apart without making "main"'s {@code Thread} object in a loop.
     */
    @Inline
    private void checkThread() {
        if (owner != null) {
            if (Threads.cooperative()) {
                if (owner != Thread.currentThread()) {
                    throw wrongThread();
                }
            } else if (hook != ShutdownHooks.running) {
                throw wrongThread();
            }
        }
    }

    /** Throws unless the running thread may use what this lifetime covers and it is still open. */
    @Inline
    void checkOpen() {
        checkThread();
        if (closed) {
            throw alreadyClosed();
        }
    }

    // Out of line, as in {@link Region}.
    private static WrongThreadException wrongThread() {
        throw new WrongThreadException("Attempted access outside owning thread");
    }

    private static IllegalStateException alreadyClosed() {
        throw new IllegalStateException("Already closed");
    }

    /**
     * Returns the address of a new block of {@code bytes} zeroed bytes, which is freed when this
     * lifetime ends. {@code reported} is the size a refusal names.
     */
    long allocate(long bytes, long reported) {
        // Growing the list allocates, so it comes before the check that the block depends on.
        if (closable) {
            if (blocks == null) {
                blocks = new long[4];
            } else if (blockCount == blocks.length) {
                long[] grown = new long[blockCount * 2];
                System.arraycopy(blocks, 0, grown, 0, blockCount);
                blocks = grown;
            }
        }
        checkOpen();
        long block = NativeMemory.allocate(bytes, !closable);
        if (block == 0) {
            throw new OutOfMemoryError("Unable to allocate " + reported + " bytes");
        }
        if (closable) {
            blocks[blockCount++] = block;
        }
        return block;
    }

    /** Runs {@code cleanup} when this lifetime ends. The caller has checked that it is open. */
    void onClose(Runnable cleanup) {
        if (!closable) {
            return;
        }
        if (cleanups == null) {
            cleanups = new ArrayList<>();
        }
        cleanups.add(cleanup);
    }

    /**
     * Keeps a closable lifetime open until {@link #release()}. A program that makes callbacks
     * does this around each call to C, because a callback could otherwise free what C reads.
     */
    @Inline
    void acquire() {
        if (closable) {
            acquired++;
        }
    }

    @Inline
    void release() {
        if (closable) {
            acquired--;
        }
    }

    void close() {
        checkThread();
        if (!closable) {
            throw new UnsupportedOperationException("Attempted to close a non-closeable session");
        }
        if (closed) {
            throw alreadyClosed();
        }
        if (acquired > 0) {
            throw new IllegalStateException("Session is acquired by " + acquired + " clients");
        }
        // Every access fails from here on, so no cleanup can reach a block through a segment.
        closed = true;
        try {
            if (cleanups != null) {
                runCleanups();
            }
        } finally {
            for (int i = 0; i < blockCount; i++) {
                NativeMemory.free(blocks[i]);
            }
            blockCount = 0;
            blocks = null;
        }
    }

    /**
     * Runs the cleanup actions, the last added first. A {@code RuntimeException} waits until the
     * others have run; an {@code Error} leaves at once.
     */
    private void runCleanups() {
        ArrayList<Runnable> pending = cleanups;
        cleanups = null;
        RuntimeException failure = null;
        for (int i = pending.size() - 1; i >= 0; i--) {
            try {
                pending.get(i).run();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else if (failure != e) {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
