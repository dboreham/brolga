package brolga.internal;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;

/**
 * File system calls for {@code java.io} and {@code java.nio.file}. Each native returns a
 * non-negative result or a negated Linux {@code errno}; paths are NUL-terminated bytes in the
 * locale's charset, as the JVM encodes them.
 */
public final class NativeFiles {
    public static final int READ = 1;
    public static final int WRITE = 2;
    public static final int APPEND = 4;
    public static final int CREATE = 8;
    public static final int CREATE_NEW = 16;
    public static final int TRUNCATE = 32;
    public static final int REJECT_DIRECTORY = 64;
    public static final int SYNC = 128;
    public static final int DSYNC = 256;
    public static final int NOFOLLOW = 512;

    public static final int ENOENT = 2;
    public static final int EACCES = 13;
    public static final int EEXIST = 17;
    public static final int EXDEV = 18;
    public static final int ENOTDIR = 20;
    public static final int EISDIR = 21;
    public static final int EINVAL = 22;
    public static final int ENOTEMPTY = 39;
    public static final int ELOOP = 40;

    public static final long KIND_FILE = 1;
    public static final long KIND_DIRECTORY = 2;
    public static final long KIND_SYMLINK = 3;

    /** Slots of a {@link #stat} result. */
    public static final int STAT_KIND = 0;
    public static final int STAT_SIZE = 1;
    public static final int STAT_MODIFIED = 2;

    /** Slots of an {@link #attributes} result. */
    public static final int ATTR_KIND = 0;
    public static final int ATTR_SIZE = 1;
    public static final int ATTR_DEVICE = 2;
    public static final int ATTR_INODE = 3;
    public static final int ATTR_MODE = 4;
    public static final int ATTR_USER = 5;
    public static final int ATTR_GROUP = 6;
    public static final int ATTR_MODIFIED_SECONDS = 7;
    public static final int ATTR_MODIFIED_NANOS = 8;
    public static final int ATTR_ACCESSED_SECONDS = 9;
    public static final int ATTR_ACCESSED_NANOS = 10;
    public static final int ATTR_CHANGED_SECONDS = 11;
    public static final int ATTR_CHANGED_NANOS = 12;
    public static final int ATTR_LINKS = 13;
    public static final int ATTR_RDEV = 14;
    public static final int ATTR_BIRTH_SECONDS = 15;
    public static final int ATTR_BIRTH_NANOS = 16;
    /** 1 when the file system records a creation time, which the two birth slots then hold. */
    public static final int ATTR_HAS_BIRTH = 17;
    /** The file type bits of the mode. */
    public static final int ATTR_TYPE = 18;
    public static final int ATTR_SLOTS = 19;

    /** Flags of {@link #setTimes}. */
    public static final int TIMES_NOFOLLOW = 1;
    public static final int TIMES_MODIFIED = 2;
    public static final int TIMES_ACCESSED = 4;
    /** The creation time, which Linux ignores. */
    public static final int TIMES_CREATED = 8;

    public static final int ACCESS_READ = 4;
    public static final int ACCESS_WRITE = 2;
    public static final int ACCESS_EXECUTE = 1;

    private NativeFiles() {
    }

    public static native int open(byte[] path, int flags);

    public static native int read(int fd, byte[] b, int off, int len);

    public static native int write(int fd, byte[] b, int off, int len);

    public static native int close(int fd);

    public static native long seek(int fd, long offset, int whence);

    /** What a read would find waiting in a pipe, terminal or socket, or 0 where it cannot tell. */
    private static native int waiting(int fd);

    /** From the position to the size, at most MAX_VALUE; 0 past the end or with no position. */
    public static int sizeLeft(int fd) {
        long[] st = new long[3];
        long position = seek(fd, 0, 1);
        if (position < 0 || fstat(fd, st) < 0) {
            return 0;
        }
        return (int) Math.max(0, Math.min(st[STAT_SIZE] - position, Integer.MAX_VALUE));
    }

    /** {@code available()} of {@code FileInputStream} and {@code System.in} (FilesAvailable). */
    public static int available(int fd) {
        long[] st = new long[3];
        return fstat(fd, st) >= 0 && st[STAT_KIND] == KIND_FILE ? sizeLeft(fd) : waiting(fd);
    }

    public static native int stat(byte[] path, int follow, long[] out);

    public static native int fstat(int fd, long[] out);

    /** Available bytes on the file store holding {@code path}, or negated errno. */
    public static native long usableSpace(byte[] path);

    /**
     * Fills {@code out} with the file store that holds {@code path}: mount point, device, type and
     * {@code ro} or {@code rw}, each followed by a NUL. Returns the length or a negated errno, and
     * 0 on Linux, where the mount table has them.
     */
    public static native int store(byte[] path, byte[] out);

    /**
     * Fills {@code out} with the absolute {@code path} and each name in it as its folder stores it.
     * Returns the length, or a negated errno with the folder that cannot be listed in {@code out}
     * and a NUL after it. On Linux, where only the stored name finds a file, it returns 0.
     */
    public static native int storedNames(byte[] path, byte[] out);

    /**
     * {@code path}, an absolute path whose links are resolved, as {@code java.io.File} gives it. On
     * macOS each name in it is in Unicode Normalization Form C, as on the JVM, whatever form its
     * folder stores. A name stays as stored where the composed one does not lead to its file, which
     * happens on volumes with older Unicode tables, such as HFS+ (decision 0077). A name that no
     * file has is composed. {@code java.nio.file} gives the stored form.
     *
     * <p>In a build for Linux the compiler calls {@link #asStored} instead, so that a program there
     * links none of the tables of {@link Normalization}.
     */
    public static String composed(String path) {
        if (Normalization.nfc(path).equals(path)) {
            return path;
        }
        StringBuilder stored = new StringBuilder();
        StringBuilder out = new StringBuilder();
        for (String name : Pieces.of(path, '/')) {
            out.append(composedIn(stored.toString(), name)).append('/');
            stored.append(name).append('/');
        }
        out.setLength(out.length() - 1);
        return out.toString();
    }

    /**
     * Puts each of {@code names}, which {@code folder} lists, in that form. Returns {@code names},
     * which can be null.
     */
    public static String[] composed(String folder, String[] names) {
        if (names != null) {
            String prefix = folder.isEmpty() ? "" : folder + "/";
            for (int i = 0; i < names.length; i++) {
                names[i] = composedIn(prefix, names[i]);
            }
        }
        return names;
    }

    /** {@code name} composed, unless {@code prefix} and that lead to another file or to none. */
    private static String composedIn(String prefix, String name) {
        String composed = Normalization.nfc(name);
        if (composed.equals(name)) {
            return name;
        }
        long[] stored = new long[ATTR_SLOTS];
        if (attributes(path(prefix + name), 0, stored) < 0) {
            return composed;
        }
        long[] found = new long[ATTR_SLOTS];
        boolean same = attributes(path(prefix + composed), 0, found) >= 0
                && found[ATTR_DEVICE] == stored[ATTR_DEVICE] && found[ATTR_INODE] == stored[ATTR_INODE];
        return same ? composed : name;
    }

    /** {@code path} as {@code java.io.File} gives it on Linux: in the form the folders store. */
    static String asStored(String path) {
        return path;
    }

    /** {@code names} as {@code java.io.File} gives them on Linux. */
    static String[] asStored(String folder, String[] names) {
        return names;
    }

    public static native long openDirectory(byte[] path);

    public static native int nextDirectory(long handle, byte[] buf);

    public static native void closeDirectory(long handle);

    public static native long openDirectoryAt(long handle, byte[] name, int nofollow);

    public static native int removeAt(long handle, byte[] name, int directory);

    public static native int moveAt(long source, byte[] from, long target, byte[] to);

    /** A null name reads the folder itself; an ordinary name may be absolute. */
    public static native int attributesAt(long handle, byte[] name, int follow, long[] out);

    public static native int chmodAt(long handle, byte[] name, int mode, int follow);

    public static native int chownAt(long handle, byte[] name, int user, int group, int follow);

    public static native int setTimesAt(long handle, byte[] name, int flags, long[] times);

    /** Reads one name from an open directory; null means end or an errno in {@code errno[0]}. */
    public static String directoryName(long handle, int[] errno) {
        byte[] buf = new byte[256];
        int n = nextDirectory(handle, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = nextDirectory(handle, buf);
        }
        if (n < 0) {
            errno[0] = -n;
            return null;
        }
        if (n == 0) {
            return null;
        }
        Charset charset = pathCharset();
        String name = new String(buf, 0, n, charset);
        if (!encodesTo(name, charset, buf, 0, n)) {
            errno[0] = EILSEQ;
            return null;
        }
        return name;
    }

    public static native int access(byte[] path, int mode);

    public static native int mkdir(byte[] path);

    public static native int remove(byte[] path, int directory);

    /** Registers a path for removal after shutdown hooks finish. */
    public static native void registerDelete(byte[] path);

    /** Fills {@link #ATTR_SLOTS} longs about {@code path}, following a final link unless 0. */
    public static native int attributes(byte[] path, int follow, long[] out);

    /**
     * {@link #attributes} with the JVM's reading of a failure: a file is missing, not an error,
     * when a parent of it is not a directory.
     */
    public static int status(byte[] path, boolean follow, long[] out) {
        int rc = attributes(path, follow ? 1 : 0, out);
        return rc == -ENOTDIR ? -ENOENT : rc;
    }

    /** Renames. With {@code replace} 0, an existing {@code to} fails with {@code EEXIST}. */
    public static native int rename(byte[] from, byte[] to, int replace);

    /** Creates a file that must not exist and returns a descriptor open for writing. */
    public static native int create(byte[] path, int mode);

    public static native int mkdirWithMode(byte[] path, int mode);

    public static native int symlink(byte[] target, byte[] path);

    /**
     * Changes the mode. With {@code byDescriptor} 0 this is {@code chmod}; otherwise the file is
     * opened and changed through its descriptor.
     */
    public static native int chmod(byte[] path, int mode, int byDescriptor);

    /** Changes owner and group; -1 leaves one alone. A final link is followed when {@code follow} is 1. */
    public static native int chown(byte[] path, int user, int group, int follow);

    /**
     * Sets the times {@code flags} names from {@code times}: modified seconds and nanoseconds, then
     * accessed and, with {@link #TIMES_CREATED}, created. The nanoseconds are never negative.
     */
    public static native int setTimes(byte[] path, int flags, long[] times);

    /** Makes a hard link {@code link} to {@code existing}; a final link in {@code existing} is not followed. */
    public static native int link(byte[] existing, byte[] link);

    /** Writes the name of a user, or of a group when {@code group} is 1, and returns its length; -1 when unknown. */
    private static native int principalName(int group, int id, byte[] buf);

    /** The name of a user or group id, or null when none exists. */
    public static String principalName(boolean group, int id) {
        byte[] buf = new byte[64];
        int n = principalName(group ? 1 : 0, id, buf);
        if (n > buf.length) {
            buf = new byte[n];
            n = principalName(group ? 1 : 0, id, buf);
        }
        return n < 0 ? null : new String(buf, 0, n, pathCharset());
    }

    /**
     * Creates a file or folder for its owner alone, as {@code path} in {@code folder}, and fills
     * {@code made}, {@link #ATTR_SLOTS} zeros, as {@link #attributes} does, with the mode that {@code
     * mode} gave before that. Returns a file's descriptor, open for writing, else 0. A failure removes
     * nothing: {@link #ATTR_KIND} is then nonzero if created, {@link #ATTR_INODE} 0 if not looked at.
     */
    public static native int createPrivate(int folder, byte[] path, int mode, int directory, long[] made);

    /**
     * Gives {@code to}, made by {@link #createPrivate}, the owner, mode, extended attributes and
     * times of {@code from}. It keeps the {@code granted} mode where the owner cannot be set. For a
     * {@code move} it fails when a resource fork does not arrive. Returns the flags for {@link
     * #lockFile} that {@code to} still lacks.
     */
    public static native int copyMetadata(int from, int to, long[] attributes, int granted, int move);

    public static native int copyLinkOwner(int folder, byte[] path, long[] attributes);

    private static native void randomBytes(byte[] b);

    /** 64 random bits from the kernel. */
    public static long randomLong() {
        byte[] bytes = new byte[8];
        randomBytes(bytes);
        long value = 0;
        for (byte b : bytes) {
            value = value << 8 | (b & 0xff);
        }
        return value;
    }

    private static native int list(byte[] path, byte[] buf);

    private static native int readlink(byte[] path, byte[] buf);

    private static native int realpath(byte[] path, byte[] buf);

    /** Sets the length of the file open as {@code fd}, growing or cutting it. */
    public static native int truncate(int fd, long length);

    private static native int strerror(int errno, byte[] buf);

    private static native int localeEncoding();

    /** The charset the JVM encodes file names in: the locale's, as for program arguments. */
    public static Charset pathCharset() {
        return switch (localeEncoding()) {
            case 0 -> StandardCharsets.UTF_8;
            case 1 -> StandardCharsets.US_ASCII;
            case 2 -> StandardCharsets.ISO_8859_1;
            case 3 -> SingleByteCharset.ISO_8859_15;
            default -> throw new IllegalStateException("unknown locale encoding");
        };
    }

    /** Whether every char of {@code s} has an encoding in {@link #pathCharset()}. */
    public static boolean encodable(String s) {
        int encoding = localeEncoding();
        if (encoding == 3) {
            // ISO-8859-15 encodes a scattered set of chars, so it answers per char.
            for (int i = 0; i < s.length(); i++) {
                if (SingleByteCharset.latin9Byte(s.charAt(i)) < 0) {
                    return false;
                }
            }
            return true;
        }
        int limit = switch (encoding) {
            case 0 -> Character.MAX_VALUE + 1;
            case 1 -> 0x80;
            case 2 -> 0x100;
            default -> throw new IllegalStateException("unknown locale encoding");
        };
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= limit) {
                return false;
            }
            if (Character.isHighSurrogate(c) && i + 1 < s.length()
                    && Character.isLowSurrogate(s.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    /** The NUL-terminated bytes of a path that contains no NUL. */
    public static byte[] path(String path) {
        byte[] encoded = path.getBytes(pathCharset());
        byte[] terminated = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, terminated, 0, encoded.length);
        return terminated;
    }

    /** The C library's message for an errno, as the JVM prints it. */
    public static String message(int errno) {
        byte[] buf = new byte[128];
        int n = strerror(errno, buf);
        if (n > buf.length) {
            buf = new byte[n];
            strerror(errno, buf);
        }
        return new String(buf, 0, n, pathCharset());
    }

    /** The exception {@code java.nio.file} throws for an errno from a call on {@code file}. */
    public static IOException nioException(int errno, String file, String other) {
        return switch (errno) {
            case ENOENT -> new NoSuchFileException(file, other, null);
            case EACCES -> new AccessDeniedException(file, other, null);
            case EEXIST -> new FileAlreadyExistsException(file, other, null);
            case ELOOP -> new FileSystemException(file, other,
                    message(errno) + " or unable to access attributes of symbolic link");
            default -> new FileSystemException(file, other, message(errno));
        };
    }

    /** The target symbolic link {@code path} stores, decoded with the path charset; null on failure. */
    public static String readlink(String path) {
        byte[] encoded = path(path);
        byte[] buf = new byte[256];
        int n = readlink(encoded, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = readlink(encoded, buf);
        }
        return n < 0 ? null : new String(buf, 0, n, pathCharset());
    }

    /**
     * {@code path} with every symbolic link resolved, decoded with the path charset; on failure
     * null, with the errno in {@code errno[0]}. The empty path names the working directory.
     */
    public static String realPath(String path, int[] errno) {
        byte[] encoded = path(path.isEmpty() ? "." : path);
        byte[] buf = new byte[256];
        int n = realpath(encoded, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = realpath(encoded, buf);
        }
        if (n < 0) {
            errno[0] = -n;
            return null;
        }
        return new String(buf, 0, n, pathCharset());
    }

    /**
     * The bytes symbolic link {@code path} stores, NUL-terminated; on failure null, with the errno
     * in {@code errno[0]}.
     */
    public static byte[] linkTarget(byte[] path, int[] errno) {
        byte[] buf = new byte[256];
        int n = readlink(path, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = readlink(path, buf);
        }
        if (n < 0) {
            errno[0] = -n;
            return null;
        }
        byte[] terminated = new byte[n + 1];
        System.arraycopy(buf, 0, terminated, 0, n);
        return terminated;
    }

    /** The errno {@link #listExact} reports for a name the path charset cannot represent. */
    public static final int EILSEQ = 84;

    /**
     * The names in a directory, each decoded with the path charset, which may lose bytes; on
     * failure null, with the errno in {@code errno[0]}.
     */
    public static String[] list(byte[] path, int[] errno) {
        return list(path, errno, false);
    }

    /**
     * The names in a directory, failing with {@link #EILSEQ} when a name does not encode back to
     * its own bytes. Such a name, turned into a path, would address another file.
     */
    public static String[] listExact(byte[] path, int[] errno) {
        return list(path, errno, true);
    }

    /** Whether {@code name} in {@code charset} is exactly {@code buf[start..end)}. */
    private static boolean encodesTo(String name, Charset charset, byte[] buf, int start, int end) {
        byte[] encoded = name.getBytes(charset);
        if (encoded.length != end - start) {
            return false;
        }
        for (int j = 0; j < encoded.length; j++) {
            if (encoded[j] != buf[start + j]) {
                return false;
            }
        }
        return true;
    }

    private static String[] list(byte[] path, int[] errno, boolean exact) {
        byte[] buf = new byte[4096];
        int n;
        while (true) {
            n = list(path, buf);
            if (n < 0) {
                errno[0] = -n;
                return null;
            }
            if (n <= buf.length) {
                break;
            }
            buf = new byte[n];
        }
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (buf[i] == 0) {
                count++;
            }
        }
        String[] names = new String[count];
        Charset charset = pathCharset();
        int start = 0;
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (buf[i] == 0) {
                String name = new String(buf, start, i - start, charset);
                if (exact && !encodesTo(name, charset, buf, start, i)) {
                    errno[0] = EILSEQ;
                    return null;
                }
                names[k++] = name;
                start = i + 1;
            }
        }
        return names;
    }

    /**
     * Holds the signals that stop the program until {@link #releaseSignals()}, so that a short run
     * of calls cannot be cut in the middle by one. A signal that arrives meanwhile is handled at
     * the release. The run must not wait, and runs do not nest.
     */
    public static native void holdSignals();

    /** Ends the run that {@link #holdSignals()} began. */
    public static native void releaseSignals();

    /**
     * Fills {@link #ATTR_SLOTS} longs, as {@link #attributes} does, for the file open as
     * {@code fd}, which may come from {@link #openPath}. This and {@link #attributesIn} give the
     * creation time with its fraction on macOS too.
     */
    public static native int descriptorAttributes(int fd, long[] out);

    /**
     * Opens the file or folder {@code name} in {@code folder} itself, a link too, without reading
     * it. The descriptor keeps the file's inode number from going to another file.
     */
    public static native int openPath(int folder, byte[] name);

    /**
     * The number of entries in the directory that {@code fd}, from {@link #openPath}, holds open,
     * whatever its path names now; or a negated errno, also when a read fails part way. {@code
     * procPath} is {@code /proc/self/fd/<fd>}, by which Linux reaches the directory.
     */
    public static native int countHeld(byte[] procPath, int fd);

    /**
     * Renames {@code from} in {@code fromFolder} to {@code to} in {@code toFolder}. With {@code replace} 0
     * an existing {@code to} fails with {@code EEXIST}, or is replaced where only a plain rename works.
     */
    public static native int renameIn(int fromFolder, byte[] from, int toFolder, byte[] to, int replace);

    /** {@link #attributes} for the entry {@code name} in {@code folder}, never following a link. */
    public static native int attributesIn(int folder, byte[] name, long[] out);

    /** {@link #remove} for the entry {@code name} in {@code folder}. */
    public static native int removeIn(int folder, byte[] name, int directory);

    /** {@code readlink} of the link that {@code fd} holds open without following it. */
    private static native int descriptorReadlink(int fd, byte[] buf);

    /**
     * The bytes of the symbolic link that {@code fd} holds open, NUL-terminated, so that they
     * belong to that link whatever its name means now; on failure null, with the errno in {@code
     * errno[0]}.
     */
    public static byte[] descriptorLinkTarget(int fd, int[] errno) {
        byte[] buf = new byte[256];
        int n = descriptorReadlink(fd, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = descriptorReadlink(fd, buf);
        }
        if (n < 0) {
            errno[0] = -n;
            return null;
        }
        byte[] terminated = new byte[n + 1];
        System.arraycopy(buf, 0, terminated, 0, n);
        return terminated;
    }

    /*
     * A call that takes a folder and a name inside it reaches the file by no path longer than the
     * name. The folder is a descriptor from openFolder, which stays on that folder whatever its
     * path names later, or WHOLE_PATH with a whole path for the name. What copies add to this
     * class goes at its end, because a line that moves changes the bytes of other programs.
     */

    /** In place of a folder: the name that goes with it is a whole path. */
    public static final int WHOLE_PATH = -1;

    /** Linux's number; macOS has another, which reaches Java unchanged. */
    public static final int ENAMETOOLONG = 36;

    /** Opens the folder at {@code path} and returns its descriptor, which {@link #close} closes. */
    public static native int openFolder(byte[] path);

    /** {@link #create} for {@code name} in {@code folder}. */
    public static native int createIn(int folder, byte[] name, int mode);

    /** {@link #mkdirWithMode} for {@code name} in {@code folder}. */
    public static native int mkdirIn(int folder, byte[] name, int mode);

    /** {@link #symlink} at {@code name} in {@code folder}. */
    public static native int symlinkIn(byte[] target, int folder, byte[] name);

    /** Opens the folder {@code name} in {@code folder} for reading, not following a link. */
    public static native int openFolderIn(int folder, byte[] name);

    /**
     * The number of entries in the folder {@code name} in {@code folder}, or a negated errno, also
     * when a read fails part way. A link there is not followed.
     */
    public static native int countIn(int folder, byte[] name);

    private static native int readlinkIn(int folder, byte[] name, byte[] buf);

    /** {@link #linkTarget} for the link {@code name} in {@code folder}. */
    public static byte[] linkTargetIn(int folder, byte[] name, int[] errno) {
        byte[] buf = new byte[256];
        int n = readlinkIn(folder, name, buf);
        while (n > buf.length) {
            buf = new byte[n];
            n = readlinkIn(folder, name, buf);
        }
        if (n < 0) {
            errno[0] = -n;
            return null;
        }
        byte[] terminated = new byte[n + 1];
        System.arraycopy(buf, 0, terminated, 0, n);
        return terminated;
    }

    /**
     * Marks {@code to} as quarantined if {@code from} is, as macOS does for a copy. The mark makes
     * the system check a downloaded program before it runs.
     */
    public static native void copyQuarantine(int from, int to);

    /** Gives the open file the {@code flags} that {@link #copyMetadata} returned. */
    public static native void lockFile(int fd, int flags);

    /**
     * Whether the JVM names both files when a copy with attributes cannot be made at {@code target}.
     * On macOS it tries a clone first, which does, unless it finds that the source is on another
     * {@code device}.
     */
    public static native int cloneNamesBoth(byte[] target, long device);
}
