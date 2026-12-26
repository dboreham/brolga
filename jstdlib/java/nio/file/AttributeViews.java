package java.nio.file;

import java.io.IOException;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.Objects;
import java.util.Set;
import brolga.internal.NativeFiles;

/** The attribute views of a path, and the changes they make to the file. */
final class AttributeViews {
    private AttributeViews() {
    }

    private static final long NANOS = 1_000_000_000L;

    /**
     * The time as nanoseconds since the epoch, held at the largest or smallest long when it does
     * not fit.
     */
    static long nanoseconds(FileTime time) {
        long seconds = time.toInstant().getEpochSecond();
        int nanos = time.toInstant().getNano();
        try {
            return Math.addExact(Math.multiplyExact(seconds, NANOS), nanos);
        } catch (ArithmeticException e) {
            return seconds < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    /**
     * Sets the times; a null one stays as it is, and the creation time stays on Linux. A time with a
     * fraction of a second before 1970 is the epoch there. macOS keeps the fraction, and reading a
     * creation time drops it.
     */
    static void setTimes(Path path, boolean follow, FileTime modified, FileTime accessed, FileTime created)
            throws IOException {
        if (modified == null && accessed == null && created == null) {
            return;
        }
        long[] times = new long[6];
        int flags = follow ? 0 : NativeFiles.TIMES_NOFOLLOW;
        if (modified != null) {
            flags |= NativeFiles.TIMES_MODIFIED;
            split(nanoseconds(modified), times, 0);
        }
        if (accessed != null) {
            flags |= NativeFiles.TIMES_ACCESSED;
            split(nanoseconds(accessed), times, 2);
        }
        if (created != null) {
            flags |= NativeFiles.TIMES_CREATED;
            split(nanoseconds(created), times, 4);
        }
        int rc = NativeFiles.setTimes(UnixPath.of(path).systemPath(), flags, times);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
    }

    /** The second a time is in, and the nanoseconds since that second began, which are never negative. */
    static void split(long nanos, long[] out, int at) {
        out[at] = Math.floorDiv(nanos, NANOS);
        out[at + 1] = Math.floorMod(nanos, NANOS);
    }

    static void setPermissions(Path path, boolean follow, Set<PosixFilePermission> permissions) throws IOException {
        setMode(path, follow, StatAttributes.bits(permissions));
    }

    /** With {@code follow} the mode is set by path, and otherwise through a descriptor of the file. */
    static void setMode(Path path, boolean follow, int mode) throws IOException {
        int rc = NativeFiles.chmod(UnixPath.of(path).systemPath(), mode, follow ? 0 : 1);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
    }

    static void setOwnerAndGroup(Path path, boolean follow, int user, int group) throws IOException {
        int rc = NativeFiles.chown(UnixPath.of(path).systemPath(), user, group, follow ? 1 : 0);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
    }

    static void setOwner(Path path, boolean follow, UserPrincipal owner) throws IOException {
        Objects.requireNonNull(owner, "'owner' is null");
        if (!(owner instanceof UnixPrincipal principal)) {
            throw new ProviderMismatchException();
        }
        if (principal.isGroup()) {
            throw new IOException("'owner' parameter can't be a group");
        }
        setOwnerAndGroup(path, follow, principal.id(), -1);
    }

    static void setGroup(Path path, boolean follow, GroupPrincipal group) throws IOException {
        Objects.requireNonNull(group, "'owner' is null");
        if (!(group instanceof UnixPrincipal principal) || !principal.isGroup()) {
            throw new ProviderMismatchException();
        }
        setOwnerAndGroup(path, follow, -1, principal.id());
    }

    /** {@code basic}: times and the attributes every file has. */
    static class Basic implements BasicFileAttributeView {
        final Path path;
        final boolean follow;

        Basic(Path path, boolean follow) {
            this.path = path;
            this.follow = follow;
        }

        @Override
        public String name() {
            return "basic";
        }

        @Override
        public BasicFileAttributes readAttributes() throws IOException {
            return new StatAttributes.Basic(StatAttributes.read(path, follow));
        }

        @Override
        public void setTimes(FileTime lastModifiedTime, FileTime lastAccessTime, FileTime createTime)
                throws IOException {
            AttributeViews.setTimes(path, follow, lastModifiedTime, lastAccessTime, createTime);
        }
    }

    /** {@code posix}: basic, with permissions, owner and group. */
    static final class Posix extends Basic implements PosixFileAttributeView {
        Posix(Path path, boolean follow) {
            super(path, follow);
        }

        @Override
        public String name() {
            return "posix";
        }

        @Override
        public PosixFileAttributes readAttributes() throws IOException {
            return StatAttributes.read(path, follow);
        }

        @Override
        public UserPrincipal getOwner() throws IOException {
            return readAttributes().owner();
        }

        @Override
        public void setOwner(UserPrincipal owner) throws IOException {
            AttributeViews.setOwner(path, follow, owner);
        }

        @Override
        public void setPermissions(Set<PosixFilePermission> perms) throws IOException {
            AttributeViews.setPermissions(path, follow, perms);
        }

        @Override
        public void setGroup(GroupPrincipal group) throws IOException {
            AttributeViews.setGroup(path, follow, group);
        }
    }

    /** {@code owner}: the owner alone. */
    static final class Owner implements FileOwnerAttributeView {
        private final Path path;
        private final boolean follow;

        Owner(Path path, boolean follow) {
            this.path = path;
            this.follow = follow;
        }

        @Override
        public String name() {
            return "owner";
        }

        @Override
        public UserPrincipal getOwner() throws IOException {
            return StatAttributes.read(path, follow).owner();
        }

        @Override
        public void setOwner(UserPrincipal owner) throws IOException {
            AttributeViews.setOwner(path, follow, owner);
        }
    }
}
