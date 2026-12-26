package java.nio.file;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Objects;
import brolga.internal.NativeFiles;

/**
 * {@code Files.copy} and {@code Files.move}.
 *
 * <p>Success, and the exception each failure throws, are the JVM's. A failure differs in one way:
 * an existing target is never removed before its replacement is in place, so it survives. A
 * replacement is built under a temporary name beside the target and renamed over it. Where a rename
 * cannot replace the target, the target is set aside under another temporary name until its
 * replacement is in place.
 *
 * <p>A temporary name is longer than most names, and the whole path to it can be longer than the
 * system accepts. So it is only ever reached by name, in its folder, which is held open: a folder
 * that is renamed or replaced meanwhile is still the one that is held. Once the target's folder is
 * held, what replaces the target is also renamed over it there.
 *
 * <p>The signals that stop the program are held while a file is set aside, so the program cannot
 * end with the old target under a temporary name. A move to another file system removes the
 * source only if it is still the file that was copied. A failure removes a copy only when what
 * it would remove is that copy, so a file that another program saved over it stays.
 */
final class FileCopying {
    private FileCopying() {
    }

    /** What {@code stat} reports about one path. */
    private static final class Entry {
        private final long[] values;

        Entry(long[] values) {
            this.values = values;
        }

        boolean isDirectory() {
            return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_DIRECTORY;
        }

        boolean isLink() {
            return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_SYMLINK;
        }

        int mode() {
            return (int) values[NativeFiles.ATTR_MODE];
        }

        boolean isSameFile(Entry other) {
            return values[NativeFiles.ATTR_DEVICE] == other.values[NativeFiles.ATTR_DEVICE]
                    && values[NativeFiles.ATTR_INODE] == other.values[NativeFiles.ATTR_INODE];
        }

        /** Whether a copy with attributes that cannot be made at {@code target} names this file too. */
        boolean isNamedToo(Path target) {
            return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_FILE
                    && NativeFiles.cloneNamesBoth(bytes(target), values[NativeFiles.ATTR_DEVICE]) != 0;
        }
    }

    private static byte[] bytes(Path path) {
        return UnixPath.of(path).systemPath();
    }

    /** The exception for a negated errno from a call on {@code file}, and {@code other} if any. */
    private static IOException failure(int rc, Path file, Path other) {
        return NativeFiles.nioException(-rc, file.toString(), other == null ? null : other.toString());
    }

    private static void check(int rc, Path path) throws IOException {
        if (rc < 0) {
            throw failure(rc, path, null);
        }
    }

    private static Entry entry(Path path, boolean follow) throws IOException {
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        check(NativeFiles.status(bytes(path), follow, values), path);
        return new Entry(values);
    }

    /**
     * The entry at {@code path} itself, or null when nothing is there. When that cannot be told,
     * the failure names {@code file} and {@code other}.
     *
     * <p>A move gives an {@code other}, and then a name too long for the system gives null too, so
     * that the move's own calls refuse it as the JVM does: within one file system the rename,
     * which names both paths, and across two the creation of the copy, which names the target.
     */
    private static Entry find(Path path, Path file, Path other) throws IOException {
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        int rc = NativeFiles.attributes(bytes(path), 0, values);
        if (rc == -NativeFiles.ENOENT || rc == -NativeFiles.ENAMETOOLONG && other != null) {
            return null;
        }
        if (rc < 0) {
            throw failure(rc, file, other);
        }
        return new Entry(values);
    }

    private static int rename(Path from, Path to, boolean replace) {
        return NativeFiles.rename(bytes(from), bytes(to), replace ? 1 : 0);
    }

    private static int remove(Path path, boolean directory) {
        return NativeFiles.remove(bytes(path), directory ? 1 : 0);
    }

    /** A name beside {@code target} that nothing else uses. Every caller creates it exclusively. */
    private static Path temporaryBeside(Path target) {
        return target.resolveSibling(".brolga-tmp-" + Long.toUnsignedString(NativeFiles.randomLong()));
    }

    /**
     * What a copy or a move puts at the target: a copy, or the source of a move. It knows its copy
     * by what the copy was made as, so that a cleanup tells it from what another program saved.
     * It knows a move's source the same way, so that an undo tells what it brings back.
     */
    private static final class Incoming {
        private static final long NO_TIME = Long.MIN_VALUE;
        private static final long NO_SIZE = -1;

        /** The name it starts at: the target, a temporary name beside it, or a move's source. */
        final Path name;
        /**
         * How a call reaches {@code name}: by itself in the target's folder for a temporary name,
         * and by its whole path otherwise.
         */
        private final int startFolder;
        private final byte[] startName;
        /** The folder of the target. */
        private final int[] folder;
        private final Path target;
        private final boolean directory;
        /** Whether it is a copy, and not the source of a move. */
        private final boolean copy;
        /** The name it has now, {@code name} or {@code target}. Null once another file has its place. */
        Path at;
        /** Whether what is at {@code name} is known to be a copy, which may then be removed. */
        private boolean removable;
        /** Whether the device and inode of the copy are known. */
        private boolean numbered;
        private long device;
        private long inode;
        /** The text of a link, which stands for it in place of the numbers. */
        private byte[] linked;
        /** The modification time the copy was given, if it was given one. */
        private long modified = NO_TIME;
        private long modifiedNanos;
        /** The modification time a file had when it was looked at, after its last write. */
        private long written = NO_TIME;
        private long writtenNanos;
        /** The length of a file's copy, once it is written. */
        private long size = NO_SIZE;
        /** When the copy was created, if its numbers were read with that and it is recorded. */
        private long born = NO_TIME;
        private long bornNanos;
        /** Whether what a failure left at the target may be the copy, its creation time moved back. */
        private boolean doubted;
        /** The flags of the original that lock a file, which the copy gets at the very end. */
        private int locks;

        Incoming(Path name, Path target, int[] folder, boolean directory, boolean copy) {
            boolean temporary = copy && name != target;
            this.name = name;
            this.startFolder = temporary ? held(folder) : NativeFiles.WHOLE_PATH;
            this.startName = temporary ? nameBytes(name.getFileName()) : bytes(name);
            this.folder = folder;
            this.target = target;
            this.directory = directory;
            this.copy = copy;
            this.at = name;
            this.removable = copy;
        }

        /** Takes the numbers and the creation time of the copy from {@code values}. */
        void made(long[] values) {
            // No file has the inode number 0: what was made could not be looked at.
            if (values[NativeFiles.ATTR_INODE] == 0) {
                return;
            }
            numbered = true;
            device = values[NativeFiles.ATTR_DEVICE];
            inode = values[NativeFiles.ATTR_INODE];
            if (values[NativeFiles.ATTR_HAS_BIRTH] != 0) {
                born = values[NativeFiles.ATTR_BIRTH_SECONDS];
                bornNanos = values[NativeFiles.ATTR_BIRTH_NANOS];
            }
        }

        /**
         * {@link #made} for a move's source, which {@code from} describes. It is read again as the
         * later looks read it: on macOS only they give the creation time's fraction.
         */
        void moving(Entry from) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            // Another file that got the source's number mostly shows a later creation second.
            boolean same = NativeFiles.attributesIn(startFolder, startName, values) == 0
                    && new Entry(values).isSameFile(from)
                    && values[NativeFiles.ATTR_BIRTH_SECONDS] == from.values[NativeFiles.ATTR_BIRTH_SECONDS];
            made(same ? values : from.values);
        }

        /** Whether {@code fd} holds the file that has the copy's numbers and creation time. */
        boolean isHeldBy(int fd) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (NativeFiles.descriptorAttributes(fd, values) != 0) {
                // What is there after the times are set could not be compared, so the copy stays.
                numbered = false;
            }
            return numbered && isNumberedAs(values);
        }

        /**
         * Takes the creation time again from {@code fd}, which holds the copy. On APFS a
         * modification time set earlier than it moves it back (fixture FilesMoveRaces).
         */
        void bornAgain(int fd) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (NativeFiles.descriptorAttributes(fd, values) == 0) {
                made(values);
            } else {
                // The copy can then no longer be told from another file, so it stays.
                numbered = false;
            }
        }

        /**
         * Locks the copy, now at the target, if its original is locked (macOS). This is the last
         * step, because a locked file can be neither renamed nor removed.
         */
        void lock() {
            if (locks == 0) {
                return;
            }
            boolean temporary = name != target;
            int fd = NativeFiles.openPath(temporary ? held(folder) : NativeFiles.WHOLE_PATH,
                    temporary ? nameBytes(target.getFileName()) : startName);
            if (fd < 0) {
                return;
            }
            try {
                // Another program can have saved its own file there since.
                if (isHeldBy(fd)) {
                    NativeFiles.lockFile(fd, locks);
                }
            } finally {
                NativeFiles.close(fd);
            }
        }

        /**
         * The failure for a new folder that does not show as the one made. It is then not removed
         * by name either.
         */
        FileSystemException notTheFolderMade() {
            removable = false;
            return new FileSystemException(target.toString(), null,
                    "the new folder could not be told from another, so it was not given its attributes");
        }

        void made(byte[] linked) {
            this.linked = linked;
        }

        /**
         * Records the modification time the copy was given. It tells the copy from one written to
         * since, and from a file that got its inode number where no creation time does.
         */
        void modified(long seconds, long nanos) {
            this.modified = seconds;
            this.modifiedNanos = nanos;
        }

        /**
         * {@link #made}, and records the modification time and length a file has now. Only for
         * values read after the last write to the copy.
         */
        void written(long[] values) {
            made(values);
            if (values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_FILE) {
                written = values[NativeFiles.ATTR_MODIFIED_SECONDS];
                writtenNanos = values[NativeFiles.ATTR_MODIFIED_NANOS];
                size = values[NativeFiles.ATTR_SIZE];
            }
        }

        /** {@link #written} for the copy that {@code fd} holds open. */
        void identify(int fd) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (NativeFiles.descriptorAttributes(fd, values) == 0) {
                written(values);
            }
        }

        /** {@link #written} for the copy at {@code name}, which only this program has used. */
        void identify() {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (NativeFiles.attributesIn(startFolder, startName, values) == 0) {
                written(values);
            }
        }

        /** Whether the file that {@code values} describe has the numbers of the copy, and its age. */
        private boolean isNumberedAs(long[] values) {
            if (values[NativeFiles.ATTR_DEVICE] != device || values[NativeFiles.ATTR_INODE] != inode) {
                return false;
            }
            return born == NO_TIME || values[NativeFiles.ATTR_HAS_BIRTH] != 0
                    && values[NativeFiles.ATTR_BIRTH_SECONDS] == born
                    && values[NativeFiles.ATTR_BIRTH_NANOS] == bornNanos;
        }

        /**
         * Whether the file has the copy's numbers and an earlier creation time. A file made since,
         * which got a freed number, has a later one unless its own was moved back.
         */
        private boolean mayHaveMovedBack(long[] values) {
            if (values[NativeFiles.ATTR_DEVICE] != device || values[NativeFiles.ATTR_INODE] != inode
                    || values[NativeFiles.ATTR_HAS_BIRTH] == 0) {
                return false;
            }
            long seconds = values[NativeFiles.ATTR_BIRTH_SECONDS];
            return seconds < born || seconds == born && values[NativeFiles.ATTR_BIRTH_NANOS] < bornNanos;
        }

        /** Whether anything is known that tells the copy from another file. */
        private boolean isIdentified() {
            return numbered || linked != null;
        }

        /**
         * Compares the copy with what is at {@code entry} in {@code in}. {@code UNKNOWN} when that
         * cannot be told.
         * What is removed on the answer must be at a name that no other program uses.
         */
        private Look lookAt(int in, byte[] entry) {
            if (linked != null) {
                int[] errno = new int[1];
                byte[] there = NativeFiles.linkTargetIn(in, entry, errno);
                if (there == null) {
                    return errno[0] == NativeFiles.EINVAL ? Look.OTHER : Look.UNKNOWN;
                }
                return Arrays.equals(there, linked) ? Look.SAME : Look.OTHER;
            }
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (!numbered || NativeFiles.attributesIn(in, entry, values) < 0) {
                return Look.UNKNOWN;
            }
            if (!isNumberedAs(values)) {
                return mayHaveMovedBack(values) ? Look.DOUBTFUL : Look.OTHER;
            }
            return hasItsSize(values) && hasItsTime(values) ? Look.SAME : Look.UNKNOWN;
        }

        /**
         * Whether the file has the length of the copy, if one is recorded. On a volume such as
         * FAT32 a file saved over the copy can get its inode number and, as coarsely as the volume
         * keeps them, its times. One of the same length is still taken for the copy.
         */
        private boolean hasItsSize(long[] values) {
            return size == NO_SIZE || values[NativeFiles.ATTR_SIZE] == size;
        }

        /** Whether the file has the modification time of the copy, if one is recorded. */
        private boolean hasItsTime(long[] values) {
            if (modified != NO_TIME) {
                return hasTimeGiven(values);
            }
            return written == NO_TIME || values[NativeFiles.ATTR_MODIFIED_SECONDS] == written
                    && values[NativeFiles.ATTR_MODIFIED_NANOS] == writtenNanos;
        }

        /**
         * Whether the file has the time the copy was given, as a file system keeps it. One that
         * keeps coarser times cuts them down, to the even second at most, and never up. Another
         * file with an earlier time inside that cut passes too, so this follows the creation time.
         */
        private boolean hasTimeGiven(long[] values) {
            long cut = modified - values[NativeFiles.ATTR_MODIFIED_SECONDS];
            long nanos = values[NativeFiles.ATTR_MODIFIED_NANOS];
            return cut == 0 ? nanos <= modifiedNanos : cut == 1 && nanos == 0
                    && (values[NativeFiles.ATTR_MODIFIED_SECONDS] & 1) == 0;
        }

        /**
         * Removes the copy that a failed move or copy leaves unused, and nothing else. A copy that
         * was renamed to the target stays there. When it stays for another reason, {@code failure}
         * says where.
         */
        void remove(Throwable failure) {
            if (at != name) {
                return;
            }
            if (name == target) {
                removeInPlace(failure);
            } else if (!removable) {
                failure.addSuppressed(untold());
            } else {
                int rc = NativeFiles.removeIn(startFolder, startName, directory ? 1 : 0);
                if (rc < 0 && rc != -NativeFiles.ENOENT) {
                    failure.addSuppressed(refused(NativeFiles.message(-rc)));
                }
            }
        }

        /**
         * {@link #remove} for a copy made at the target, where another program may since have
         * saved a file. What is there is set aside, looked at and put back unless it is the copy.
         */
        private void removeInPlace(Throwable failure) {
            if (!isIdentified()) {
                failure.addSuppressed(untold());
                return;
            }
            NativeFiles.holdSignals();
            try {
                SetAside there;
                try {
                    there = SetAside.of(folder, name, directory);
                } catch (NoSuchFileException gone) {
                    return;
                } catch (IOException stays) {
                    failure.addSuppressed(refused(reasonOf(stays)));
                    return;
                }
                Look found = lookAt(there.folder, there.asideName);
                int rc = 0;
                if (found == Look.SAME) {
                    rc = there.delete();
                    if (rc == 0) {
                        return;
                    }
                }
                if (!there.restore(failure)) {
                    return;
                }
                if (found == Look.SAME) {
                    failure.addSuppressed(refused(NativeFiles.message(-rc)));
                } else if (found != Look.OTHER) {
                    failure.addSuppressed(untold());
                }
            } finally {
                NativeFiles.releaseSignals();
            }
        }

        private FileSystemException refused(String why) {
            return left("could not be removed (" + why + ")");
        }

        private FileSystemException untold() {
            return left("could not be told from another file");
        }

        private FileSystemException left(String why) {
            return new FileSystemException(name.toString(), name == target ? null : target.toString(),
                    why + ", so it was left at " + name);
        }
    }

    static Path copy(Path source, Path target, CopyOption[] options) throws IOException {
        UnixPath.of(source);
        UnixPath.of(target);
        boolean replace = false;
        boolean preserve = false;
        boolean follow = true;
        for (CopyOption option : options) {
            if (option == StandardCopyOption.REPLACE_EXISTING) {
                replace = true;
            } else if (option == StandardCopyOption.COPY_ATTRIBUTES) {
                preserve = true;
            } else if (option == LinkOption.NOFOLLOW_LINKS) {
                follow = false;
            } else {
                Objects.requireNonNull(option);
                throw new UnsupportedOperationException("Unsupported copy option: " + option);
            }
        }
        Entry from = entry(source, follow);
        // The JVM reports a source it cannot read before it looks at the target.
        if (!from.isLink()) {
            check(NativeFiles.access(bytes(source), NativeFiles.ACCESS_READ), source);
        }
        Entry to;
        try {
            to = find(target, target, null);
        } catch (FileSystemException failure) {
            if (preserve && from.isNamedToo(target)) {
                find(target, source, target);
            }
            throw failure;
        }
        if (to == null) {
            int[] folder = {CLOSED};
            try {
                Incoming incoming = new Incoming(target, target, folder, from.isDirectory(), true);
                create(source, from, preserve, incoming, NOT_PINNED, false);
                incoming.lock();
            } finally {
                close(folder);
            }
            return target;
        }
        if (to.isSameFile(from)) {
            return target;
        }
        if (!replace) {
            throw new FileAlreadyExistsException(target.toString());
        }
        checkReplaceable(target, to, source, follow);
        int[] folder = {CLOSED};
        try {
            // The JVM has read a folder's attributes by then and needs nothing else from it.
            if (!from.isDirectory() && !isReachableWithout(folder, target, to, source, follow)) {
                throw new NoSuchFileException(source.toString(),
                        preserve && from.isNamedToo(target) ? target.toString() : null, null);
            }
            Incoming incoming =
                    new Incoming(temporaryIn(folder, target), target, folder, from.isDirectory(), true);
            // Only a folder can be refused after the copy has taken its name.
            create(source, from, preserve, incoming, NOT_PINNED, to.isDirectory());
            try {
                replaceBeside(incoming, target, to);
            } catch (Throwable failure) {
                incoming.remove(failure);
                throw failure;
            }
            incoming.lock();
        } finally {
            close(folder);
        }
        return target;
    }

    static long copy(InputStream in, Path target, CopyOption[] options) throws IOException {
        Objects.requireNonNull(in);
        boolean replace = asksToReplace(options);
        Entry to = replace ? find(target, target, null) : null;
        if (to == null) {
            // There is nothing to keep, so the stream goes straight to the target. As on the JVM, a
            // failure leaves there what arrived.
            return drain(in, createNew(NativeFiles.WHOLE_PATH, bytes(target), target));
        }
        // The empty path names the current directory, which the JVM refuses to replace.
        if (target.toString().isEmpty()) {
            throw new FileSystemException("", null, "Invalid argument");
        }
        checkReplaceable(target, to, null, false);
        return replaceWith(in, target, to);
    }

    /**
     * Whether the options of a copy from a stream ask for a replacement, which is all they may
     * ask for. The first that asks for something else is the one refused.
     */
    private static boolean asksToReplace(CopyOption[] options) {
        for (CopyOption option : options) {
            if (option != StandardCopyOption.REPLACE_EXISTING) {
                Objects.requireNonNull(option, "options contains 'null'");
                throw new UnsupportedOperationException(option + " not supported");
            }
        }
        return options.length > 0;
    }

    /** Creates {@code name} in {@code folder}, where nothing may be. A failure names {@code target}. */
    private static int createNew(int folder, byte[] name, Path target) throws IOException {
        int fd = NativeFiles.createIn(folder, name, 0666);
        check(fd, target);
        return fd;
    }

    /**
     * Has {@code in} write all it has left to {@code fd}, closes {@code fd} and returns the count.
     * The stream may close what it writes to, so nothing else closes or reads {@code fd}.
     */
    private static long drain(InputStream in, int fd) throws IOException {
        try (OutputStream out = new DescriptorStreams.Output(fd)) {
            return in.transferTo(out);
        }
    }

    static Path move(Path source, Path target, CopyOption[] options) throws IOException {
        UnixPath.of(source);
        UnixPath.of(target);
        boolean replace = false;
        boolean atomic = false;
        for (CopyOption option : options) {
            if (option == StandardCopyOption.REPLACE_EXISTING) {
                replace = true;
            } else if (option == StandardCopyOption.ATOMIC_MOVE) {
                atomic = true;
            } else if (option != LinkOption.NOFOLLOW_LINKS) {
                // A move never follows a link, so NOFOLLOW_LINKS asks for nothing.
                Objects.requireNonNull(option);
                throw new UnsupportedOperationException("Unsupported option: " + option);
            }
        }
        if (atomic) {
            int rc = rename(source, target, true);
            if (rc == -NativeFiles.EXDEV) {
                throw new AtomicMoveNotSupportedException(source.toString(), target.toString(),
                        NativeFiles.message(-rc));
            }
            if (rc < 0) {
                throw NativeFiles.nioException(-rc, source.toString(), target.toString());
            }
            return target;
        }
        Entry from = entry(source, false);
        // The JVM asks this of a folder before it looks at the target.
        if (from.isDirectory()) {
            check(NativeFiles.access(bytes(source), NativeFiles.ACCESS_WRITE), source);
        }
        Entry to = find(target, source, target);
        if (to == null) {
            int rc = rename(source, target, false);
            if (rc == -NativeFiles.EEXIST) {
                throw new FileAlreadyExistsException(target.toString());
            }
            if (rc == -NativeFiles.EXDEV) {
                int[] folder = {CLOSED};
                try {
                    moveAcross(source, target, folder, null);
                } finally {
                    close(folder);
                }
            } else if (rc < 0) {
                throw failure(rc, source, target);
            }
            return target;
        }
        if (to.isSameFile(from)) {
            return target;
        }
        if (!replace) {
            throw new FileAlreadyExistsException(target.toString());
        }
        checkReplaceable(target, to, source, false);
        int[] folder = {CLOSED};
        try {
            if (!isReachableWithout(folder, target, to, source, false)) {
                throw new NoSuchFileException(source.toString(), target.toString(), null);
            }
            Incoming moved = new Incoming(source, target, folder, from.isDirectory(), false);
            moved.moving(from);
            if (!replace(moved, target, to, source, target)) {
                moveAcross(source, target, folder, to);
            }
        } finally {
            close(folder);
        }
        return target;
    }

    /** The source of a move was replaced before its contents or attributes were read. */
    private static final class SourceChanged extends IOException {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Moves to another file system: copies with the attributes, puts the copy in place, then
     * removes the source. A failure leaves the source and the old target, except as {@link #swapIn}
     * and {@link #removeSource} say.
     *
     * <p>A source that another process replaces meanwhile is never removed. The move then fails
     * with the replacement at the source. A new target keeps the copy. An old target stays as it
     * was, and the copy waits beside it under a temporary name that the failure gives.
     *
     * <p>The source is opened once, without reading it, and that descriptor stays open to the end,
     * so no other file can be given its inode number. The attributes, the contents and the final
     * comparison all belong to that file.
     */
    private static void moveAcross(Path source, Path target, int[] folder, Entry to) throws IOException {
        int pin = NativeFiles.openPath(NativeFiles.WHOLE_PATH, bytes(source));
        check(pin, source);
        try {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            check(NativeFiles.descriptorAttributes(pin, values), source);
            moveAcross(source, new Entry(values), pin, target, folder, to);
        } finally {
            NativeFiles.close(pin);
        }
    }

    private static void moveAcross(Path source, Entry from, int pin, Path target, int[] folder, Entry to)
            throws IOException {
        // The JVM looks into a source folder before it makes a new target, and after it deletes an
        // old one (file_trees "move other/full"). A file can arrive later, so it is looked at again.
        if (to == null && from.isDirectory()) {
            requireEmpty(source, pin);
        }
        // A new target is written in place.
        Path name = to == null ? target : temporaryIn(folder, target);
        Incoming incoming = new Incoming(name, target, folder, from.isDirectory(), true);
        try {
            create(source, from, true, incoming, pin, false);
        } catch (SourceChanged changed) {
            FileSystemException replaced =
                    new FileSystemException(source.toString(), target.toString(), REPLACED);
            for (Throwable suppressed : changed.getSuppressed()) {
                replaced.addSuppressed(suppressed);
            }
            throw replaced;
        }
        FileSystemException replaced;
        try {
            if (from.isDirectory()) {
                requireEmpty(source, pin);
            }
            replaced = to == null
                    ? removeSource(source, from, target)
                    : swapIn(incoming, source, from, target, to);
        } catch (IOException failure) {
            // A source name that holds a file, the original or another, leaves nothing to lose.
            // An empty name or one that cannot be read may mean the copy is all that is left.
            if (incoming.at != null && !isOccupied(source)) {
                throw keeping(failure, source, target, incoming.at);
            }
            incoming.remove(failure);
            throw failure;
        } catch (RuntimeException | Error thrown) {
            incoming.remove(thrown);
            throw thrown;
        }
        if (replaced != null) {
            throw replaced;
        }
    }

    /**
     * {@code failure}, with the report that the move left the source name empty or unreadable and
     * kept the complete copy at {@code where}.
     */
    private static FileSystemException keeping(IOException failure, Path source, Path target, Path where) {
        FileSystemException kept = new FileSystemException(source.toString(), target.toString(),
                reasonOf(failure) + "; nothing could be read at the source name, so the complete copy was kept at "
                        + where);
        kept.initCause(failure);
        for (Throwable suppressed : failure.getSuppressed()) {
            kept.addSuppressed(suppressed);
        }
        return kept;
    }

    /** What a look at a file, once it has a name that no other program uses, found. */
    private enum Look {
        /** It is the file that was looked for: the one that was copied, or the copy. */
        SAME,
        /** It is another file. */
        OTHER,
        /** It may be the copy with its creation time moved back, so it stays where it was. */
        DOUBTFUL,
        /** The name holds nothing. */
        MISSING,
        /** It could not be looked at. */
        UNKNOWN
    }

    /**
     * Copies {@code in} over the existing {@code target}, which keeps its name until the whole copy
     * is written beside it.
     */
    private static long replaceWith(InputStream in, Path target, Entry to) throws IOException {
        int[] folder = {CLOSED};
        try {
            Incoming incoming = new Incoming(temporaryIn(folder, target), target, folder, false, true);
            int fd = createNew(incoming.startFolder, incoming.startName, target);
            // Only a folder can be refused after the copy has taken its name, and the copy must then
            // be told from other files. The stream may close fd, and another file may be saved at the
            // temporary name while it is read, so a second descriptor holds the copy.
            int second = to.isDirectory() ? NativeFiles.openPath(incoming.startFolder, incoming.startName) : -1;
            try {
                long count = drain(in, fd);
                if (second >= 0) {
                    incoming.identify(second);
                }
                replaceBeside(incoming, target, to);
                return count;
            } catch (Throwable failure) {
                incoming.remove(failure);
                throw failure;
            } finally {
                if (second >= 0) {
                    NativeFiles.close(second);
                }
            }
        } finally {
            close(folder);
        }
    }

    /** Whether something, of any kind, has the name {@code path}. */
    private static boolean isOccupied(Path path) {
        return NativeFiles.attributes(bytes(path), 0, new long[NativeFiles.ATTR_SLOTS]) == 0;
    }

    /** What {@code failure} says went wrong, without its names. */
    private static String reasonOf(IOException failure) {
        String reason = failure instanceof FileSystemException
                ? ((FileSystemException) failure).getReason() : failure.getMessage();
        return reason == null ? failure.getClass().getSimpleName() : reason;
    }

    /** The head of a failure that says what was found at the source. */
    private static String found(Look look, boolean sourceBack, IOException unknown) {
        if (look == Look.MISSING) {
            return "was removed during the move";
        }
        if (look == Look.OTHER) {
            return sourceBack ? REPLACED : "was replaced during the move";
        }
        return "could not be checked during the move (" + reasonOf(unknown) + ")";
    }

    private static final String REPLACED = "was replaced during the move, so it was left in place";

    /**
     * Removes the source of a move that has made its copy at {@code target}. Returns null once it
     * is removed, and the failure to throw when the source is no longer the file that {@code
     * from} describes, which is left where it is.
     *
     * <p>The source is renamed aside and looked at there, because a name can come to mean another
     * file between a look and a removal.
     */
    private static FileSystemException removeSource(Path source, Entry from, Path target)
            throws IOException {
        int[] sources = {CLOSED};
        NativeFiles.holdSignals();
        try {
            SetAside original = SetAside.of(sources, source, from);
            Look look;
            IOException unknown = null;
            try {
                look = original.isSameFile(from) ? Look.SAME : Look.OTHER;
            } catch (IOException failure) {
                look = Look.UNKNOWN;
                unknown = failure;
            }
            if (look != Look.SAME) {
                IOException trouble = new IOException();
                boolean sourceBack = original.restore(trouble);
                FileSystemException replaced =
                        new FileSystemException(source.toString(), target.toString(),
                                found(look, sourceBack, unknown) + "; the copy is at the target"
                                        + (sourceBack ? "" : ", and what was at the source is at "
                                                + original.aside));
                for (Throwable suppressed : trouble.getSuppressed()) {
                    replaced.addSuppressed(suppressed);
                }
                return replaced;
            }
            int rc = original.delete();
            if (rc < 0) {
                IOException failure = notDeleted(rc, source);
                original.restore(failure);
                throw failure;
            }
            return null;
        } finally {
            close(sources);
            NativeFiles.releaseSignals();
        }
    }

    /**
     * Puts {@code incoming} at the existing {@code target} and removes {@code source}. The old target
     * and the source are only renamed, which can be undone, until one of them is removed. Returns
     * null once both are done. When the source is no longer the file that {@code from} describes,
     * it puts everything back, which leaves the copy at its temporary name, and returns the failure
     * to throw. It also returns the failure when a source folder is gone and the old target cannot
     * be removed, and when a source folder cannot be removed and the unused copy already has been.
     *
     * <p>Removing the old target is also the only way to learn that a directory which cannot be
     * listed is not empty.
     */
    private static FileSystemException swapIn(Incoming incoming, Path source, Entry from, Path target,
            Entry to) throws IOException {
        int[] sources = {CLOSED};
        NativeFiles.holdSignals();
        try {
            return swapInHeld(incoming, sources, source, from, target, to);
        } finally {
            close(sources);
            NativeFiles.releaseSignals();
        }
    }

    private static FileSystemException swapInHeld(Incoming incoming, int[] sources, Path source, Entry from,
            Path target, Entry to) throws IOException {
        Path copy = incoming.name;
        SetAside old = SetAside.of(incoming.folder, target, to);
        int rc = NativeFiles.renameIn(incoming.startFolder, incoming.startName, old.folder, old.pathName, 0);
        if (rc < 0) {
            IOException failure = failure(rc, target, null);
            old.restore(failure);
            throw failure;
        }
        incoming.at = target;
        SetAside original = null;
        Look look;
        IOException unknown = null;
        try {
            // Renaming the source takes the permission that removing it takes.
            original = SetAside.of(sources, source, from);
            look = original.isSameFile(from) ? Look.SAME : Look.OTHER;
        } catch (IOException failure) {
            if (original == null && isOccupied(source)) {
                // A file holds the source name and stays where it is, so the copy is not needed.
                withdraw(incoming, target, old, failure);
                throw failure;
            }
            look = original == null && failure instanceof NoSuchFileException
                    ? Look.MISSING : Look.UNKNOWN;
            unknown = failure;
        }
        if (look != Look.SAME) {
            // The old target stays, and the copy may be all that is left of the file. Each undo
            // is tried whatever the others did, and the failure says where each file ended up.
            IOException trouble = new IOException();
            if (unknown != null) {
                trouble.addSuppressed(unknown);
            }
            boolean sourceBack = original == null || original.restore(trouble);
            int moved = takeBack(incoming, target, trouble);
            boolean copyBack = incoming.at == copy;
            if (moved < 0) {
                trouble.addSuppressed(new FileSystemException(copy.toString(), target.toString(),
                        "could not be moved back (" + NativeFiles.message(-moved)
                                + "), so the copy is still at " + target));
            }
            // The old target's name is taken while the copy is there.
            boolean oldBack = copyBack && old.restore(trouble);
            String head = found(look, sourceBack, unknown);
            // A source that was never set aside has no location to give.
            String reason;
            if (sourceBack && copyBack && oldBack) {
                reason = head + "; the old target is back and a complete copy is at " + copy;
            } else {
                reason = head + "; "
                        + (original == null ? "" : "what was at the source is at "
                                + (sourceBack ? source : original.aside) + ", ")
                        + "the old target is at " + (oldBack ? target : old.aside)
                        + (incoming.at != null ? " and a complete copy is at " + incoming.at
                                : incoming.doubted ? " and what is at the target could not be told from the copy"
                                : " and another file has taken the copy's place at the target");
            }
            FileSystemException replaced = new FileSystemException(source.toString(), target.toString(), reason);
            for (Throwable suppressed : trouble.getSuppressed()) {
                replaced.addSuppressed(suppressed);
            }
            return replaced;
        }
        // A source folder is empty, so nothing is lost by removing it first. rmdir refuses one that
        // has gained a file, and the old target is then still there to put back.
        //
        // An old folder not known to list as empty is removed before the source instead, because
        // rmdir takes it only if it is empty, and a refusal leaves everything to put back. At worst
        // that loses an empty folder's own mode, owner and attributes, when a file is saved into the
        // source at that moment.
        if (from.isDirectory() && old.mayGoAfterSource()) {
            rc = original.delete();
            if (rc < 0) {
                IOException failure = notDeleted(rc, source);
                boolean sourceBack = original.restore(failure);
                withdraw(incoming, target, old, failure);
                if (sourceBack && incoming.at != target) {
                    // The unused copy goes while signals are still held, so none can leave it
                    // behind. The failure is returned, as no copy is left to keep.
                    incoming.remove(failure);
                    return (FileSystemException) failure;
                }
                throw failure;
            }
            rc = old.delete();
            if (rc < 0) {
                // The new folder is complete and stays, and the old target stays aside.
                FileSystemException failure = (FileSystemException) notDeleted(rc, old.aside);
                failure.addSuppressed(old.left());
                return failure;
            }
            return null;
        }
        rc = old.delete();
        if (rc < 0) {
            IOException failure = notDeleted(rc, target);
            if (original.restore(failure)) {
                withdraw(incoming, target, old, failure);
            } else {
                // The source has only a temporary name now, so the copy stays at the target.
                failure.addSuppressed(old.left());
            }
            throw failure;
        }
        rc = original.delete();
        if (rc < 0) {
            // The new target is complete and stays, and the source gets its name back.
            IOException failure = notDeleted(rc, source);
            original.restore(failure);
            throw failure;
        }
        return null;
    }

    /**
     * Renames what is at {@code target} back to the name {@code incoming} started at. Returns 0 or
     * a negated errno. A file that another program has saved over a copy goes back to the target
     * instead, and {@code incoming} is then gone. For a move's source, {@code failure} says when
     * what came back is another file.
     */
    private static int takeBack(Incoming incoming, Path target, IOException failure) {
        int in = held(incoming.folder);
        byte[] there = nameBytes(target.getFileName());
        int rc = NativeFiles.renameIn(in, there, incoming.startFolder, incoming.startName, 0);
        if (rc < 0) {
            return rc;
        }
        incoming.at = incoming.name;
        incoming.removable = false;
        Look found = incoming.lookAt(incoming.startFolder, incoming.startName);
        if (!incoming.copy) {
            // A move's source goes back to its own name whatever it is now: another file may have
            // had that name before the move took it.
            if (found != Look.SAME) {
                failure.addSuppressed(new FileSystemException(incoming.name.toString(), target.toString(),
                        (found == Look.OTHER ? "is not the file" : "could not be checked to be the file")
                                + " that was to be moved; it was at " + target + " and is now at "
                                + incoming.name));
            }
            return 0;
        }
        incoming.removable = found == Look.SAME;
        if (found == Look.OTHER || found == Look.DOUBTFUL) {
            incoming.at = null;
            incoming.doubted = found == Look.DOUBTFUL;
            int back = NativeFiles.renameIn(incoming.startFolder, incoming.startName, in, there, 0);
            if (back >= 0 && incoming.doubted) {
                failure.addSuppressed(new FileSystemException(target.toString(), null,
                        "could not be told from another file, so it was left at " + target));
            }
            if (back < 0) {
                failure.addSuppressed(new FileSystemException(incoming.name.toString(), target.toString(),
                        "could not be moved back (" + NativeFiles.message(-back) + "), so what was at "
                                + target + " is now at " + incoming.name));
            }
        }
        return 0;
    }

    /** {@link #takeBack}, then puts the old target back unless another file has the target. */
    private static void withdraw(Incoming incoming, Path target, SetAside old, IOException failure) {
        int rc = takeBack(incoming, target, failure);
        if (rc < 0) {
            // A copy that stays at the target is not missed anywhere. A move's source is.
            if (!incoming.copy) {
                failure.addSuppressed(notMovedBack(target, incoming.name, rc));
            }
            failure.addSuppressed(old.stranded(rc));
        } else if (incoming.at == null) {
            failure.addSuppressed(old.left());
        } else {
            old.restore(failure);
        }
    }

    /** The failure to rename what was at {@code from} back there, which leaves it at {@code now}. */
    private static FileSystemException notMovedBack(Path now, Path from, int rc) {
        return new FileSystemException(now.toString(), from.toString(),
                "could not be moved back (" + NativeFiles.message(-rc) + "), so what was at "
                        + from + " is now at " + now);
    }

    private static IOException notDeleted(int rc, Path path) {
        return rc == -NativeFiles.ENOTEMPTY || rc == -NativeFiles.EEXIST
                ? new DirectoryNotEmptyException(path.toString())
                : failure(rc, path, null);
    }

    /**
     * Throws unless the directory that {@code pin} holds open is empty. The listing reads that
     * directory, whatever the name {@code directory} means now.
     */
    private static void requireEmpty(Path directory, int pin) throws IOException {
        int count = NativeFiles.countHeld(NativeFiles.path("/proc/self/fd/" + pin), pin);
        check(count, directory);
        if (count > 0) {
            throw new DirectoryNotEmptyException(directory.toString());
        }
    }

    /** The {@code pin} of a copy, which holds no source open. */
    private static final int NOT_PINNED = -1;

    /**
     * Makes the copy of {@code source} that {@code incoming} names, where nothing may be: a file
     * with its contents, an empty directory, or the same link. A failure removes what it made, by
     * the rule of {@link Incoming#remove}. Errors about the copy name the target.
     *
     * <p>Records in {@code incoming} what it made. {@code identify} asks for that even where it
     * takes a call of its own, as for a file or folder made without {@code preserve}.
     *
     * <p>A move passes {@code pin}, a descriptor that holds the source open, and {@code from} then
     * describes that file. The copy reads only that file, not a link or another file that has
     * taken the name, and throws {@link SourceChanged} before it writes anything else when the
     * name no longer means it.
     */
    private static void create(Path source, Entry from, boolean preserve, Incoming incoming, int pin,
            boolean identify) throws IOException {
        Path target = incoming.target;
        Entry bound = pin == NOT_PINNED ? null : from;
        if (from.isLink()) {
            int[] errno = new int[1];
            byte[] linked = pin == NOT_PINNED
                    ? NativeFiles.linkTarget(bytes(source), errno)
                    : NativeFiles.descriptorLinkTarget(pin, errno);
            if (linked == null) {
                check(-errno[0], source);
            }
            check(NativeFiles.symlinkIn(linked, incoming.startFolder, incoming.startName), target);
            if (preserve) {
                NativeFiles.copyLinkOwner(incoming.startFolder, incoming.startName, from.values);
            }
            incoming.made(linked);
        } else if (!from.isDirectory()) {
            createFile(source, from, preserve, incoming, bound, identify);
        } else if (!preserve) {
            check(NativeFiles.mkdirIn(incoming.startFolder, incoming.startName, from.mode() & 01777), target);
            if (identify) {
                incoming.identify();
            }
        } else {
            long[] made = new long[NativeFiles.ATTR_SLOTS];
            createPrivate(null, from, incoming, made);
            try {
                preserveDirectory(source, from, incoming, (int) made[NativeFiles.ATTR_MODE], bound);
                incoming.modified(from.values[NativeFiles.ATTR_MODIFIED_SECONDS],
                        from.values[NativeFiles.ATTR_MODIFIED_NANOS]);
            } catch (Throwable failure) {
                incoming.remove(failure);
                throw failure;
            }
        }
    }

    /**
     * Makes the file or folder of {@code incoming} with {@link NativeFiles#createPrivate}, which
     * fills {@code made}, and returns its result. What a failure left behind is removed by the
     * copy's own rule. A failure can name {@code source}, which is null for a move.
     */
    private static int createPrivate(Path source, Entry from, Incoming incoming, long[] made)
            throws IOException {
        int mode = from.mode() & 01777;
        int rc = NativeFiles.createPrivate(incoming.startFolder, incoming.startName, mode,
                incoming.directory ? 1 : 0, made);
        if (rc >= 0) {
            incoming.made(made);
            return rc;
        }
        boolean both = source != null && incoming.name == incoming.target && from.isNamedToo(incoming.target);
        IOException failure = failure(rc, both ? source : incoming.target, both ? incoming.target : null);
        if (made[NativeFiles.ATTR_KIND] != 0) {
            // Nothing has been written to it.
            incoming.written(made);
            incoming.remove(failure);
        }
        throw failure;
    }

    /** Opens {@code source} for reading, as the file {@code bound} describes when it is not null. */
    private static int openSource(Path source, Entry bound) throws IOException {
        int in = NativeFiles.open(bytes(source), bound == null ? NativeFiles.READ
                : NativeFiles.READ | NativeFiles.NOFOLLOW);
        if (bound != null && in == -NativeFiles.ELOOP) {
            throw new SourceChanged();
        }
        check(in, source);
        if (bound != null) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            int rc = NativeFiles.descriptorAttributes(in, values);
            if (rc < 0 || !new Entry(values).isSameFile(bound)) {
                NativeFiles.close(in);
                check(rc, source);
                throw new SourceChanged();
            }
        }
        return in;
    }

    private static void preserveDirectory(Path source, Entry from, Incoming incoming, int granted,
            Entry bound) throws IOException {
        Path target = incoming.target;
        int in = openSource(source, bound);
        try {
            int out = incoming.startFolder == NativeFiles.WHOLE_PATH
                    ? NativeFiles.open(incoming.startName, NativeFiles.READ | NativeFiles.NOFOLLOW)
                    : NativeFiles.openFolderIn(incoming.startFolder, incoming.startName);
            check(out, target);
            try {
                preserve(in, out, from, granted, incoming, bound != null);
            } finally {
                NativeFiles.close(out);
            }
        } finally {
            NativeFiles.close(in);
        }
    }

    private static void createFile(Path source, Entry from, boolean preserve, Incoming incoming,
            Entry bound, boolean identify) throws IOException {
        Path target = incoming.target;
        int in = openSource(source, bound);
        try {
            // The new file gets the permission and sticky bits, less the umask. With
            // COPY_ATTRIBUTES it is private until it has its owner.
            long[] made = new long[NativeFiles.ATTR_SLOTS];
            int out = preserve
                    ? createPrivate(bound == null ? source : null, from, incoming, made)
                    : NativeFiles.createIn(incoming.startFolder, incoming.startName, from.mode() & 01777);
            check(out, target);
            boolean open = true;
            try {
                NativeFiles.copyQuarantine(in, out);
                long length = transfer(in, out, source, target);
                if (preserve) {
                    preserve(in, out, from, (int) made[NativeFiles.ATTR_MODE], incoming, bound != null);
                    incoming.size = length;
                    incoming.modified(from.values[NativeFiles.ATTR_MODIFIED_SECONDS],
                            from.values[NativeFiles.ATTR_MODIFIED_NANOS]);
                } else if (identify) {
                    incoming.identify(out);
                }
                open = false;
                check(NativeFiles.close(out), target);
            } catch (Throwable failure) {
                // A new target may have to be told from what is saved over it or written to it. The
                // open descriptor keeps any other file from having its inode number.
                if (open && incoming.name == target) {
                    incoming.identify(out);
                }
                incoming.remove(failure);
                throw failure;
            } finally {
                if (open) {
                    NativeFiles.close(out);
                }
            }
        } finally {
            NativeFiles.close(in);
        }
    }

    /** Copies all of {@code in} to {@code out} and returns how many bytes that was. */
    private static long transfer(int in, int out, Path source, Path target) throws IOException {
        byte[] buf = new byte[65536];
        long length = 0;
        while (true) {
            int n = NativeFiles.read(in, buf, 0, buf.length);
            if (n == 0) {
                return length;
            }
            int rc = n < 0 ? n : NativeFiles.write(out, buf, 0, n);
            if (rc < 0) {
                throw new FileSystemException(source.toString(), target.toString(), NativeFiles.message(-rc));
            }
            length += n;
        }
    }

    private static void preserve(int in, int out, Entry from, int granted, Incoming incoming,
            boolean move) throws IOException {
        Path target = incoming.target;
        // A file's descriptor made it. A folder is opened by name, where another may be by now.
        if (from.isDirectory() && !incoming.isHeldBy(out)) {
            throw incoming.notTheFolderMade();
        }
        int rc = NativeFiles.copyMetadata(in, out, from.values, granted, move ? 1 : 0);
        incoming.bornAgain(out);
        check(rc, target);
        incoming.locks = rc;
    }

    /**
     * Throws for a target directory that cannot be deleted because of what it is. {@code source}
     * is the file that would replace it, or null for a stream.
     */
    private static void checkReplaceable(Path target, Entry to, Path source, boolean follow)
            throws IOException {
        if (!to.isDirectory()) {
            return;
        }
        Path name = target.getFileName();
        if (name != null && (name.toString().equals(".") || name.toString().equals(".."))) {
            // rmdir refuses both names, so this removes nothing and only reports why.
            int rc = remove(target, true);
            if (rc == -NativeFiles.ENOTEMPTY || rc == -NativeFiles.EEXIST) {
                throw new DirectoryNotEmptyException(target.toString());
            }
            check(rc, target);
        }
        // A directory that cannot be listed is found out when it is removed, unless the source
        // is inside it.
        String[] names = NativeFiles.list(bytes(target), new int[1]);
        if (name == null) {
            // The root has no name to set aside. rmdir never removes it, and reports why.
            check(remove(target, true), target);
        }
        if (names != null ? names.length > 0 : source != null && isUnder(source, follow, to)) {
            throw new DirectoryNotEmptyException(target.toString());
        }
    }

    /** Whether the file that {@code source} names lies somewhere under {@code directory}. */
    private static boolean isUnder(Path source, boolean follow, Entry directory) {
        Path path = source;
        // Linux follows at most 40 links.
        for (int links = 0; follow && links < 40; links++) {
            String linked = NativeFiles.readlink(path.toString());
            if (linked == null) {
                break;
            }
            path = path.resolveSibling(linked);
        }
        String name = String.valueOf(path.getFileName());
        Path parent = name.equals(".") || name.equals("..") ? path.resolve("..") : path.getParent();
        Path above = parent == null ? Path.of(".") : parent;
        Entry below = null;
        while (true) {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            if (NativeFiles.attributes(bytes(above), 1, values) != 0) {
                return false;
            }
            Entry here = new Entry(values);
            if (here.isSameFile(directory)) {
                return true;
            }
            // The root is its own parent.
            if (below != null && here.isSameFile(below)) {
                return false;
            }
            below = here;
            above = above.resolve("..");
        }
    }

    /**
     * Whether {@code source} still names a file with {@code target} gone. A source reached through
     * a target that is a link or a directory does not, and the JVM, which deletes the target first,
     * fails for it.
     */
    private static boolean isReachableWithout(int[] folder, Path target, Entry to, Path source,
            boolean follow) throws IOException {
        if (!to.isLink() && !to.isDirectory()) {
            return true;
        }
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        NativeFiles.holdSignals();
        try {
            SetAside old = SetAside.of(folder, target, to);
            boolean reachable = NativeFiles.attributes(bytes(source), follow ? 1 : 0, values) == 0;
            old.restore();
            return reachable;
        } finally {
            NativeFiles.releaseSignals();
        }
    }

    /**
     * Renames {@code incoming} over the existing {@code target}. Returns false when the two are on
     * different file systems. Any other failure is thrown, naming {@code file} and {@code other},
     * with the target as it was.
     */
    private static boolean replace(Incoming incoming, Path target, Entry to, Path file, Path other)
            throws IOException {
        NativeFiles.holdSignals();
        try {
            return replaceHeld(incoming, target, to, file, other);
        } finally {
            NativeFiles.releaseSignals();
        }
    }

    private static boolean replaceHeld(Incoming incoming, Path target, Entry to, Path file, Path other)
            throws IOException {
        // A move whose target's folder is not open is first tried by the two paths, which needs
        // none.
        int rc = incoming.folder[0] == CLOSED
                ? rename(incoming.name, target, true)
                : NativeFiles.renameIn(incoming.startFolder, incoming.startName, held(incoming.folder),
                        nameBytes(target.getFileName()), 1);
        if (rc == 0) {
            incoming.at = target;
            return true;
        }
        if (rc == -NativeFiles.EXDEV) {
            return false;
        }
        // rename(2) puts no directory over a file and no file over a directory. With the target
        // set aside it can, and any other failure happens again.
        SetAside old = SetAside.of(incoming.folder, target, to);
        rc = NativeFiles.renameIn(incoming.startFolder, incoming.startName, old.folder, old.pathName, 0);
        if (rc < 0) {
            IOException failure = failure(rc, file, other);
            old.restore(failure);
            throw failure;
        }
        incoming.at = target;
        rc = old.delete();
        if (rc < 0) {
            IOException failure = notDeleted(rc, target);
            withdraw(incoming, target, old, failure);
            throw failure;
        }
        return true;
    }

    /** {@link #replace} with a copy made beside the target, which is on its file system. */
    private static void replaceBeside(Incoming incoming, Path target, Entry to) throws IOException {
        if (!replace(incoming, target, to, target, null)) {
            throw failure(-NativeFiles.EXDEV, target, null);
        }
    }

    /** The bytes of one name, for a call that takes a folder and a name inside it. */
    private static byte[] nameBytes(Path name) {
        return NativeFiles.path(name.toString());
    }

    /** The folder that holds {@code path}, as bytes. */
    private static byte[] folderBytes(Path path) {
        Path parent = path.getParent();
        return bytes(parent == null ? Path.of("") : parent);
    }

    /**
     * A file or directory renamed to a temporary name beside its own, which can be undone. Every
     * call names it in its held folder, so none needs a path longer than the one the file already
     * has, and all of them reach the same folder.
     */
    private static final class SetAside {
        private final Path path;
        private final Path aside;
        private final boolean directory;
        private final int folder;
        private final byte[] pathName;
        private final byte[] asideName;

        private SetAside(int folder, Path path, Path aside, boolean directory) {
            this.path = path;
            this.aside = aside;
            this.directory = directory;
            this.folder = folder;
            this.pathName = nameBytes(path.getFileName());
            this.asideName = nameBytes(aside.getFileName());
        }

        static SetAside of(int[] folder, Path path, Entry entry) throws IOException {
            return of(folder, path, entry.isDirectory());
        }

        static SetAside of(int[] folder, Path path, boolean directory) throws IOException {
            Path aside = temporaryBeside(path);
            SetAside set = new SetAside(open(folder, path), path, aside, directory);
            check(NativeFiles.renameIn(set.folder, set.pathName, set.folder, set.asideName, 0), path);
            return set;
        }

        /**
         * Whether it is the file {@code expected} describes. When that cannot be told, the failure
         * is thrown and it stays aside.
         */
        boolean isSameFile(Entry expected) throws IOException {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            int rc = NativeFiles.attributesIn(folder, asideName, values);
            if (rc < 0) {
                throw failure(rc, path, null);
            }
            return new Entry(values).isSameFile(expected);
        }

        /** Puts it back. */
        void restore() throws IOException {
            int rc = NativeFiles.renameIn(folder, asideName, folder, pathName, 0);
            if (rc < 0) {
                throw stranded(rc);
            }
        }

        /**
         * Puts it back after {@code failure}, which carries any second failure. Returns whether it
         * is back.
         */
        boolean restore(Throwable failure) {
            int rc = NativeFiles.renameIn(folder, asideName, folder, pathName, 0);
            if (rc < 0) {
                failure.addSuppressed(stranded(rc));
            }
            return rc == 0;
        }

        /** The failure to put it back, which tells the user where it is. */
        FileSystemException stranded(int rc) {
            return notMovedBack(aside, path, rc);
        }

        /** Tells the user where it is, when it stays aside. */
        FileSystemException left() {
            return new FileSystemException(aside.toString(), path.toString(),
                    "what was at " + path + " is now at " + aside);
        }

        /**
         * Whether a source folder may be removed before this, judged by what is aside now, where no
         * save by name reaches it. A folder must be known to list as empty. A file or link must not
         * be known to have become a folder.
         */
        boolean mayGoAfterSource() {
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            boolean folderNow = NativeFiles.attributesIn(folder, asideName, values) == 0
                    && new Entry(values).isDirectory();
            if (!directory) {
                return !folderNow;
            }
            return folderNow && NativeFiles.countIn(folder, asideName) == 0;
        }

        /** Removes it. Returns 0 or a negated errno. */
        int delete() {
            return NativeFiles.removeIn(folder, asideName, directory ? 1 : 0);
        }
    }

    /*
     * A folder that a copy or a move holds open is one element: its descriptor, or CLOSED until
     * something is done by name in it. It is not a class, because a new class in the library
     * changes the bytes of programs that copy no file.
     */
    // No call takes this for a folder. -1 stands for a whole path, and -2 or -100 for the working
    // directory, so a name below CLOSED fails instead of being looked up there.
    private static final int CLOSED = Integer.MIN_VALUE;

    /**
     * The descriptor of the folder that holds {@code file}, which this opens into {@code folder}
     * unless it is open. A failure names {@code file}.
     */
    private static int open(int[] folder, Path file) throws IOException {
        if (folder[0] == CLOSED) {
            int opened = NativeFiles.openFolder(folderBytes(file));
            check(opened, file);
            folder[0] = opened;
        }
        return folder[0];
    }

    /** The descriptor of a folder that has been opened. */
    private static int held(int[] folder) {
        if (folder[0] == CLOSED) {
            throw new IllegalStateException("the folder is not open");
        }
        return folder[0];
    }

    private static void close(int[] folder) {
        if (folder[0] != CLOSED) {
            NativeFiles.close(folder[0]);
        }
    }

    /** A new temporary name beside {@code target}, whose folder this opens into {@code folder}. */
    private static Path temporaryIn(int[] folder, Path target) throws IOException {
        Path name = temporaryBeside(target);
        open(folder, target);
        return name;
    }
}
