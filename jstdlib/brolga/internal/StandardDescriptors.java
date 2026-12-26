package brolga.internal;

/**
 * Which of descriptors 1 and 2 the program has closed. {@code System.out}, {@code System.err} and
 * every stream on {@code FileDescriptor.out} and {@code err} ask here, so one close fails them all.
 * It stands alone so that closing a standard stream links no file stream.
 */
public final class StandardDescriptors {
    private static int closed;

    private StandardDescriptors() {
    }

    public static boolean isClosed(int fd) {
        return fd <= 2 && (closed & 1 << fd) != 0;
    }

    public static void markClosed(int fd) {
        if (fd <= 2) {
            closed |= 1 << fd;
        }
    }

    /** Closes {@code fd} once; what the runtime answers changes nothing the program can see. */
    public static void close(int fd) {
        if (!isClosed(fd)) {
            markClosed(fd);
            NativeFiles.close(fd);
        }
    }
}
