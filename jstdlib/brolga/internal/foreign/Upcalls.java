package brolga.internal.foreign;

/** The stubs through which C calls Java. */
public final class Upcalls {
    private Upcalls() {
    }

    /**
     * Returns the address of a new stub that calls {@code handle}, an {@link Upcallable} whose
     * method type has {@code descriptor}, or 0 when the system gives no memory for it.
     */
    static long open(Object handle, String descriptor) {
        return open0(handle, descriptor);
    }

    private static native long open0(Object handle, String descriptor);

    /** Closes the stub at {@code address}. */
    static native void close(long address);

    /**
     * Runs one callback: the runtime calls this with the stub's handle and the address of the
     * argument words, and gives C the returned word. An exception that leaves the handle ends the
     * program, as a probe shows a JVM do: the trace, this line and status 1, with no
     * {@code finally} block of the code that called C.
     */
    public static long run(Object handle, long words) {
        try {
            return ((Upcallable) handle).__jrtUpcall(words);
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

    /** The {@code boolean} that C passed, true when the low byte is not zero, as on a JVM. */
    public static boolean truth(long word) {
        return (word & 0xff) != 0;
    }
}
