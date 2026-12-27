package brolga.internal;

/**
 * The folder the program started in, which relative paths resolve against. It does not follow the
 * {@code user.dir} property when a program changes it. A {@code -Duser.dir} option can name a
 * folder other than the working directory. {@code java.nio.file} then resolves relative paths
 * against it, while the system calls behind {@code java.io} still use the working directory.
 *
 * <p>A program started in a folder that was deleted has no such folder. OpenJDK does not start
 * there. This runtime does, and only what needs the folder fails (fixture DeletedStartFolder).
 */
public final class StartDirectory {
    private static String path;
    private static boolean redirected;

    private StartDirectory() {
    }

    /**
     * Records the folder, and whether it is not the working directory. {@code System} calls this
     * before a program can reach its properties. A null folder is one that could not be told.
     */
    public static void set(String directory, boolean differsFromWorkingDirectory) {
        path = directory;
        redirected = differsFromWorkingDirectory;
    }

    /** Whether the folder is not the working directory. */
    public static boolean redirected() {
        init();
        return redirected;
    }

    public static String path() {
        init();
        if (path == null) {
            throw unknown();
        }
        return path;
    }

    /** Whether there is no folder to name, once {@code System} has looked. */
    public static boolean isUnknown() {
        init();
        return path == null;
    }

    /** What OpenJDK says when it cannot start for this. */
    public static Error unknown() {
        return new Error("Could not determine current working directory");
    }

    private static void init() {
        if (path == null) {
            System.getProperties();
        }
    }
}
