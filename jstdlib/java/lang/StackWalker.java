package java.lang;

import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Written from the API documentation of {@code java.lang.StackWalker}; what it leaves open is
 * settled by the fixture {@code StackWalking}. The frames come from the runtime's frame table.
 */
public final class StackWalker {
    public enum Option {
        RETAIN_CLASS_REFERENCE,
        DROP_METHOD_INFO,
        SHOW_REFLECT_FRAMES,
        /** Shows nothing extra: there are no hidden frames to show (see the status row). */
        SHOW_HIDDEN_FRAMES
    }

    public interface StackFrame {
        String getClassName();

        Class<?> getDeclaringClass();

        String getMethodName();

        /** By probe, ours also needs {@code RETAIN_CLASS_REFERENCE}. */
        default String getDescriptor() {
            throw new UnsupportedOperationException();
        }

        String getFileName();

        int getLineNumber();

        boolean isNativeMethod();

        StackTraceElement toStackTraceElement();
    }

    /** The slots of a walk's array ahead of its frame handles, which the runtime keeps. */
    private static final int HEADER = 4;

    /** How many frames one call to the runtime reads. */
    private static final int BATCH = 16;

    /** By probe, {@code getInstance()} returns one instance. */
    private static final StackWalker DEFAULT = new StackWalker(false, false);

    private final boolean retain;
    private final boolean dropMethodInfo;

    private StackWalker(boolean retain, boolean dropMethodInfo) {
        this.retain = retain;
        this.dropMethodInfo = dropMethodInfo;
    }

    public static StackWalker getInstance() {
        return DEFAULT;
    }

    public static StackWalker getInstance(Option option) {
        Objects.requireNonNull(option);
        return new StackWalker(option == Option.RETAIN_CLASS_REFERENCE,
                option == Option.DROP_METHOD_INFO);
    }

    public static StackWalker getInstance(Set<Option> options) {
        for (Option option : options) {
            Objects.requireNonNull(option);
        }
        return new StackWalker(options.contains(Option.RETAIN_CLASS_REFERENCE),
                options.contains(Option.DROP_METHOD_INFO));
    }

    public static StackWalker getInstance(Set<Option> options, int estimateDepth) {
        if (estimateDepth <= 0) {
            throw new IllegalArgumentException("estimateDepth must be > 0");
        }
        return getInstance(options);
    }

    public <T> T walk(Function<? super Stream<StackFrame>, ? extends T> function) {
        Objects.requireNonNull(function);
        return run(function);
    }

    /** The runtime starts a walk two frames out: past this method and the one that calls it. */
    private <T> T run(Function<? super Stream<StackFrame>, ? extends T> function) {
        long[] batch = new long[HEADER + BATCH];
        if (!open(batch)) {
            throw new OutOfMemoryError("Java heap space");
        }
        Frames frames = new Frames(this, batch);
        try {
            return function.apply(StreamSupport.stream(frames, false));
        } finally {
            frames.closed = true;
        }
    }

    public void forEach(Consumer<? super StackFrame> action) {
        Objects.requireNonNull(action);
        run(frames -> {
            frames.forEach(action);
            return null;
        });
    }

    public Class<?> getCallerClass() {
        if (!retain) {
            throw new UnsupportedOperationException(
                    "This stack walker does not have RETAIN_CLASS_REFERENCE access");
        }
        long caller = callerFrame();
        // The runtime's -2: no memory to decode the frame table (test stack_walk_refused).
        if (caller == -2) {
            throw new OutOfMemoryError("Java heap space");
        }
        if (caller < 0) {
            throw new IllegalCallerException("no caller frame");
        }
        return classOf(caller);
    }

    /** The compiler keeps the class of each frame only in a program that compiles this method. */
    private static Class<?> classOf(long frame) {
        return frameClassObject(frame);
    }

    /** The frames of one walk, read from the live stack a batch at a time. */
    private static final class Frames implements Spliterator<StackFrame> {
        private final StackWalker walker;
        private final long[] batch;
        private final Thread owner = Thread.currentThread();
        private int count;
        private int next;
        boolean closed;

        Frames(StackWalker walker, long[] batch) {
            this.walker = walker;
            this.batch = batch;
        }

        /** The cursor points into the stack of the walking thread, while the walk lasts. */
        private void check() {
            if (closed) {
                throw new IllegalStateException("This stack stream is not valid for walking.");
            }
            Thread current = Thread.currentThread();
            if (current != owner) {
                throw new IllegalStateException("Invalid thread walking this stack stream: "
                        + current.getName() + " " + owner.getName());
            }
        }

        @Override
        public boolean tryAdvance(Consumer<? super StackFrame> action) {
            check();
            if (next == count) {
                count = next(batch);
                next = 0;
                if (count == 0) {
                    return false;
                }
            }
            // By probe (fixture StackWalking): a null action throws only when a frame is left,
            // and the failed call uses that frame up.
            action.accept(new Frame(walker, batch[HEADER + next++]));
            return true;
        }

        @Override
        public Spliterator<StackFrame> trySplit() {
            return null;
        }

        @Override
        public long estimateSize() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int characteristics() {
            return ORDERED | IMMUTABLE;
        }
    }

    private static final class Frame implements StackFrame {
        private final StackWalker walker;
        private final long handle;

        Frame(StackWalker walker, long handle) {
            this.walker = walker;
            this.handle = handle;
        }

        private void requireMethodInfo() {
            if (walker.dropMethodInfo) {
                throw new UnsupportedOperationException();
            }
        }

        private void requireClassAccess() {
            if (!walker.retain) {
                throw new UnsupportedOperationException("No access to RETAIN_CLASS_REFERENCE");
            }
        }

        @Override
        public String getClassName() {
            return frameClass(handle);
        }

        @Override
        public Class<?> getDeclaringClass() {
            requireClassAccess();
            return classOf(handle);
        }

        @Override
        public String getMethodName() {
            requireMethodInfo();
            return frameMethod(handle);
        }

        @Override
        public String getDescriptor() {
            requireMethodInfo();
            requireClassAccess();
            return frameDescriptor(handle);
        }

        @Override
        public String getFileName() {
            requireMethodInfo();
            return frameFile(handle);
        }

        @Override
        public int getLineNumber() {
            requireMethodInfo();
            return frameLine(handle);
        }

        @Override
        public boolean isNativeMethod() {
            requireMethodInfo();
            return false;
        }

        @Override
        public StackTraceElement toStackTraceElement() {
            requireMethodInfo();
            return StackTraceElement.__jrtFrame(frameClass(handle), frameMethod(handle),
                    frameFile(handle), frameLine(handle), frameIsLibrary(handle));
        }

        @Override
        public String toString() {
            // By probe, a walker without method information prints the name and a space.
            return walker.dropMethodInfo ? getClassName() + " " : toStackTraceElement().toString();
        }
    }

    private static native boolean open(long[] batch);

    private static native int next(long[] batch);

    private static native long callerFrame();

    private static native Class<?> frameClassObject(long frame);

    private static native String frameDescriptor(long frame);

    private static native String frameClass(long frame);

    private static native String frameMethod(long frame);

    private static native String frameFile(long frame);

    private static native int frameLine(long frame);

    private static native boolean frameIsLibrary(long frame);
}
