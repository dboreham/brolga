package brolga.internal;

import java.io.PrintStream;
import java.io.PrintWriter;

/**
 * The static methods that implement {@code Throwable}'s stack trace methods. The runtime
 * captures return addresses in {@code fillInStackTrace()} and answers for each frame; this
 * class builds the {@code StackTraceElement}s and prints traces in the format of
 * {@code Throwable.printStackTrace}, calling the same overridable methods the JVM calls.
 *
 * <p>Printing a captured trace works from frame handles and never creates a
 * {@code StackTraceElement}, so a program that only prints traces does not reach that class's
 * methods. A trace {@code setStackTrace} assigned is printed through {@code Object}'s methods
 * for the same reason.
 */
public final class Throwables {
    private Throwables() {
    }

    /** The visible frames of {@code t}'s captured trace, as handles for the methods below. */
    private static native long[] frames(Throwable t);

    private static native String frameClass(long frame);

    private static native String frameMethod(long frame);

    private static native String frameFile(long frame);

    private static native int frameLine(long frame);

    private static native boolean frameIsLibrary(long frame);

    /** The frame as {@code StackTraceElement.toString} prints it. */
    private static native String frameText(long frame);

    /** Whether the two frames would make equal {@code StackTraceElement}s. */
    private static native boolean sameFrame(long a, long b);

    /** The trace {@code setStackTrace} assigned, or null. */
    private static native StackTraceElement[] assignedTrace(Throwable t);

    private static native void assignTrace(Throwable t, StackTraceElement[] trace);

    /** The message {@code t} was constructed with, without calling {@code getMessage()}. */
    public static native String detailMessage(Throwable t);

    /** Gives {@code to} the trace of {@code from}, captured or assigned. */
    public static native void shareTrace(Throwable from, Throwable to);

    /** False when {@code t}'s constructor made its stack trace unwritable. */
    private static native boolean writable(Throwable t);

    public static StackTraceElement[] getStackTrace(Throwable t) {
        StackTraceElement[] assigned = assignedTrace(t);
        if (assigned != null) {
            return assigned.clone();
        }
        long[] frames = frames(t);
        StackTraceElement[] trace = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            long f = frames[i];
            trace[i] = StackTraceElement.__jrtFrame(frameClass(f), frameMethod(f), frameFile(f),
                    frameLine(f), frameIsLibrary(f));
        }
        return trace;
    }

    public static void setStackTrace(Throwable t, StackTraceElement[] stackTrace) {
        StackTraceElement[] copy = stackTrace.clone();
        int filled = 0;
        while (filled < copy.length && copy[filled] != null) {
            filled++;
        }
        if (filled < copy.length) {
            throw new NullPointerException("stackTrace[" + decimal(filled) + "]");
        }
        // The elements are checked even where the trace cannot be written.
        if (writable(t)) {
            assignTrace(t, copy);
        }
    }

    public static void printStackTrace(Throwable t) {
        t.printStackTrace(System.err);
    }

    public static void printStackTrace(Throwable t, PrintStream s) {
        print(t, new Sink() {
            @Override
            void println(Object line) {
                s.println(line);
            }
        });
    }

    public static void printStackTrace(Throwable t, PrintWriter s) {
        print(t, new Sink() {
            @Override
            void println(Object line) {
                s.println(line);
            }
        });
    }

    /** The stream or writer a trace is printed to. */
    private abstract static class Sink {
        abstract void println(Object line);
    }

    /** The trace a throwable prints: the one {@code setStackTrace} assigned, or its frames. */
    private static final class Trace {
        /** Typed as {@code Object} so printing reaches the element methods only by dispatch. */
        private final Object[] assigned;
        private final long[] frames;

        Trace(Throwable t) {
            assigned = assignedTrace(t);
            frames = assigned == null ? frames(t) : null;
        }

        int length() {
            return assigned != null ? assigned.length : frames.length;
        }

        String line(int i) {
            return assigned != null ? assigned[i].toString() : frameText(frames[i]);
        }

        /** Whether frame {@code i} equals frame {@code j} of {@code other}. */
        boolean same(int i, Trace other, int j) {
            if (assigned == null && other.assigned == null) {
                return sameFrame(frames[i], other.frames[j]);
            }
            if (assigned != null && other.assigned != null) {
                return assigned[i].equals(other.assigned[j]);
            }
            return assigned != null
                    ? assigned[i].equals(new Frame(other.frames[j]))
                    : other.assigned[j].equals(new Frame(frames[i]));
        }
    }

    /**
     * A captured frame, for comparing with an assigned element. The comparison runs in
     * {@code StackTraceElement.equals}, so a program reaches it only once it has elements.
     */
    public static final class Frame {
        private final long handle;

        private Frame(long handle) {
            this.handle = handle;
        }
    }

    /**
     * Whether {@code e} equals the element a captured frame makes: a library class in the
     * {@code java.base} module, a program class in the application loader's unnamed module.
     */
    public static boolean sameAsFrame(StackTraceElement e, Frame f) {
        long frame = f.handle;
        boolean library = frameIsLibrary(frame);
        return e.getLineNumber() == frameLine(frame)
                && e.getClassName().equals(frameClass(frame))
                && e.getMethodName().equals(frameMethod(frame))
                && equal(e.getFileName(), frameFile(frame))
                && equal(e.getClassLoaderName(), library ? null : "app")
                && equal(e.getModuleName(), library ? "java.base" : null)
                && e.getModuleVersion() == null;
    }

    /**
     * {@code n}, at least 0, in decimal. Written out here because {@code StringBuilder}'s int
     * formatting would add its number code to every program that can print a trace.
     */
    public static String decimal(int n) {
        char[] digits = new char[10];
        int start = digits.length;
        do {
            digits[--start] = (char) ('0' + n % 10);
            n /= 10;
        } while (n != 0);
        return new String(digits, start, digits.length - start);
    }

    private static boolean equal(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /**
     * The throwables printed so far, compared by identity. A chain, because a trace has few
     * causes and a set would add a hash map to every program that can print one.
     */
    private static final class Seen {
        private final Throwable printed;
        private Seen next;

        Seen(Throwable first) {
            printed = first;
        }

        /** Adds {@code t}, or returns false when it is already present. */
        boolean add(Throwable t) {
            Seen last = this;
            while (last.printed != t) {
                if (last.next == null) {
                    last.next = new Seen(t);
                    return true;
                }
                last = last.next;
            }
            return false;
        }
    }

    private static void print(Throwable t, Sink s) {
        Seen seen = new Seen(t);
        s.println(t);
        Trace trace = new Trace(t);
        for (int i = 0; i < trace.length(); i++) {
            s.println("\tat " + trace.line(i));
        }
        printEnclosedOf(t, s, trace, "", seen);
    }

    /** Prints the suppressed exceptions and the cause of {@code t}, whose trace is {@code trace}. */
    private static void printEnclosedOf(Throwable t, Sink s, Trace trace, String prefix,
            Seen seen) {
        for (Throwable suppressed : t.getSuppressed()) {
            printEnclosed(suppressed, s, trace, "Suppressed: ", prefix + "\t", seen);
        }
        Throwable cause = t.getCause();
        if (cause != null) {
            printEnclosed(cause, s, trace, "Caused by: ", prefix, seen);
        }
    }

    /**
     * Prints {@code t}, a cause or suppressed exception of a throwable whose trace is
     * {@code enclosing}. The frames the two traces end with in common print as one
     * {@code ... n more} line.
     */
    private static void printEnclosed(Throwable t, Sink s, Trace enclosing, String caption,
            String prefix, Seen seen) {
        if (!seen.add(t)) {
            s.println(prefix + caption + "[CIRCULAR REFERENCE: " + t + "]");
            return;
        }
        Trace trace = new Trace(t);
        int length = trace.length();
        int outer = enclosing.length();
        int common = 0;
        while (common < length && common < outer
                && trace.same(length - 1 - common, enclosing, outer - 1 - common)) {
            common++;
        }
        s.println(prefix + caption + t);
        for (int i = 0; i < length - common; i++) {
            s.println(prefix + "\tat " + trace.line(i));
        }
        if (common > 0) {
            s.println(prefix + "\t... " + decimal(common) + " more");
        }
        printEnclosedOf(t, s, trace, prefix, seen);
    }
}
