package brolga.internal.foreign;

import java.lang.foreign.AddressLayout;
import java.lang.foreign.MemorySegment;

/** The stubs through which C calls Java. */
public final class Upcalls {
    private Upcalls() {
    }

    /** What one stub runs, which the runtime keeps alive until the stub closes. */
    private static final class Callback {
        final Upcallable target;
        /** The layouts that size the segments for the addresses C passes. */
        final Signature signature;

        Callback(Upcallable target, Signature signature) {
            this.target = target;
            this.signature = signature;
        }
    }

    /**
     * Returns the address of a new stub that calls {@code target}, a handle of the type of
     * {@code signature}, or 0 when the system gives no memory for it.
     */
    static long open(Upcallable target, Signature signature) {
        // The runtime takes an address as the long that carries it.
        String descriptor = signature.toMethodType().descriptorString()
                .replace("Ljava/lang/foreign/MemorySegment;", "J");
        return open0(new Callback(target, signature), descriptor);
    }

    private static native long open0(Object callback, String descriptor);

    /** Closes the stub at {@code address}. */
    static native void close(long address);

    /**
     * Runs one callback: the runtime calls this with what the stub runs and the address of the
     * argument words, and gives C the returned word. An exception that leaves the handle ends the
     * program, as a probe shows a JVM do: the trace, this line and status 1, with no
     * {@code finally} block of the code that called C.
     */
    public static long run(Object callback, long words) {
        try {
            Callback called = (Callback) callback;
            return called.target.__jrtUpcall(words, called.signature);
        } catch (Throwable thrown) {
            try {
                report(thrown);
            } finally {
                // Whatever the report did: UpcallEscapeProbe's pst0-throws ends with status 1.
                // UpcallExitProbe's plain case runs a shutdown hook, so this is not `halt`.
                System.exit(1);
            }
            throw new AssertionError("exit returned");
        }
    }

    /**
     * Prints what a JVM prints for an exception that left a callback. UpcallEscapeProbe's
     * handlers case calls no uncaught-exception handler, pst calls {@code printStackTrace()},
     * and after pst0-throws nothing more is printed. UpcallExitProbe's line case shows the
     * last line going to {@code println(String)} of {@code System.err}.
     */
    private static void report(Throwable thrown) {
        thrown.printStackTrace();
        System.err.println("Unrecoverable uncaught exception encountered. The VM will now exit");
    }

    /**
     * The segment for the address that C passed as argument {@code index}: global, and of the size
     * of what the layout says it points at. An address that is not aligned for that throws.
     */
    public static MemorySegment segment(Object signature, int index, long word) {
        return Region.returned((AddressLayout) ((Signature) signature).argument(index), word);
    }

    /** The word C gets for a returned segment. A JVM checks no more than that there is one. */
    public static long address(MemorySegment segment) {
        return segment.address();
    }

    /** The {@code boolean} that C passed, true when the low byte is not zero, as on a JVM. */
    public static boolean truth(long word) {
        return (word & 0xff) != 0;
    }
}
