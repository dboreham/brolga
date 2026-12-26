package java.nio.file;

import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.Set;
import brolga.internal.NativeFiles;

/** What one {@code stat} of a file returned, as the attributes a program reads. */
final class StatAttributes implements PosixFileAttributes {
    private final long[] values;

    StatAttributes(long[] values) {
        this.values = values;
    }

    /** Reads {@code path}; a missing file, or one below a file, is {@code NoSuchFileException}. */
    static StatAttributes read(Path path, boolean follow) throws java.io.IOException {
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        int rc = NativeFiles.status(UnixPath.of(path).systemPath(), follow, values);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        return new StatAttributes(values);
    }

    /** As {@link #read}, but a file below a file is {@code Not a directory}, as the system reports it. */
    static StatAttributes readExact(Path path, boolean follow) throws java.io.IOException {
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        int rc = NativeFiles.attributes(UnixPath.of(path).systemPath(), follow ? 1 : 0, values);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        return new StatAttributes(values);
    }

    /** The basic attributes alone: what is read as {@code BasicFileAttributes} is not posix attributes. */
    static final class Basic implements BasicFileAttributes {
        private final StatAttributes all;

        Basic(StatAttributes all) {
            this.all = all;
        }

        @Override
        public FileTime lastModifiedTime() {
            return all.lastModifiedTime();
        }

        @Override
        public FileTime lastAccessTime() {
            return all.lastAccessTime();
        }

        @Override
        public FileTime creationTime() {
            return all.creationTime();
        }

        @Override
        public boolean isRegularFile() {
            return all.isRegularFile();
        }

        @Override
        public boolean isDirectory() {
            return all.isDirectory();
        }

        @Override
        public boolean isSymbolicLink() {
            return all.isSymbolicLink();
        }

        @Override
        public boolean isOther() {
            return all.isOther();
        }

        @Override
        public long size() {
            return all.size();
        }

        @Override
        public Object fileKey() {
            return all.fileKey();
        }
    }

    long value(int slot) {
        return values[slot];
    }

    @Override
    public FileTime lastModifiedTime() {
        return FileTime.__jrtOfFile(values[NativeFiles.ATTR_MODIFIED_SECONDS], values[NativeFiles.ATTR_MODIFIED_NANOS]);
    }

    @Override
    public FileTime lastAccessTime() {
        return FileTime.__jrtOfFile(values[NativeFiles.ATTR_ACCESSED_SECONDS], values[NativeFiles.ATTR_ACCESSED_NANOS]);
    }

    /** The creation time where the file system records one, and the modification time elsewhere. */
    @Override
    public FileTime creationTime() {
        if (values[NativeFiles.ATTR_HAS_BIRTH] != 0) {
            return FileTime.__jrtOfFile(values[NativeFiles.ATTR_BIRTH_SECONDS], values[NativeFiles.ATTR_BIRTH_NANOS]);
        }
        return lastModifiedTime();
    }

    FileTime changeTime() {
        return FileTime.__jrtOfFile(values[NativeFiles.ATTR_CHANGED_SECONDS], values[NativeFiles.ATTR_CHANGED_NANOS]);
    }

    @Override
    public boolean isRegularFile() {
        return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_FILE;
    }

    @Override
    public boolean isDirectory() {
        return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_DIRECTORY;
    }

    @Override
    public boolean isSymbolicLink() {
        return values[NativeFiles.ATTR_KIND] == NativeFiles.KIND_SYMLINK;
    }

    @Override
    public boolean isOther() {
        return !isRegularFile() && !isDirectory() && !isSymbolicLink();
    }

    @Override
    public long size() {
        return values[NativeFiles.ATTR_SIZE];
    }

    @Override
    public Object fileKey() {
        long device = values[NativeFiles.ATTR_DEVICE];
        long inode = values[NativeFiles.ATTR_INODE];
        return new FileKey(device, inode);
    }

    /** The device and inode that name a file. */
    private record FileKey(long device, long inode) {
        @Override
        public String toString() {
            return "(dev=" + Long.toHexString(device) + ",ino=" + inode + ")";
        }
    }

    boolean isSameFile(StatAttributes other) {
        return values[NativeFiles.ATTR_DEVICE] == other.values[NativeFiles.ATTR_DEVICE]
                && values[NativeFiles.ATTR_INODE] == other.values[NativeFiles.ATTR_INODE];
    }

    long device() {
        return values[NativeFiles.ATTR_DEVICE];
    }

    long inode() {
        return values[NativeFiles.ATTR_INODE];
    }

    /** The file type bits and the permission bits together, as {@code st_mode}. */
    int mode() {
        return (int) (values[NativeFiles.ATTR_TYPE] | values[NativeFiles.ATTR_MODE]);
    }

    @Override
    public UserPrincipal owner() {
        return UnixPrincipal.user((int) values[NativeFiles.ATTR_USER]);
    }

    @Override
    public GroupPrincipal group() {
        return (GroupPrincipal) UnixPrincipal.group((int) values[NativeFiles.ATTR_GROUP]);
    }

    @Override
    public Set<PosixFilePermission> permissions() {
        return permissions((int) values[NativeFiles.ATTR_MODE]);
    }

    static Set<PosixFilePermission> permissions(int mode) {
        Set<PosixFilePermission> set = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] all = PosixFilePermission.values();
        for (int i = 0; i < 9; i++) {
            if ((mode & (0400 >> i)) != 0) {
                set.add(all[i]);
            }
        }
        return set;
    }

    /**
     * The mode that one initial attribute of a new file gives. Permissions are the only thing a
     * file can be created with, under the name either of two views has for them.
     */
    static int initialBits(FileAttribute<?> attribute) {
        return switch (attribute.name()) {
            case "posix:permissions", "unix:permissions" -> {
                @SuppressWarnings("unchecked")
                Set<PosixFilePermission> permissions = (Set<PosixFilePermission>) attribute.value();
                yield bits(permissions);
            }
            // By probe, the refusal asks for the name a second time.
            default -> throw new UnsupportedOperationException(
                    "'" + attribute.name() + "' not supported as initial attribute");
        };
    }

    /** The nine permission bits of {@code permissions}; a null element is an error. */
    static int bits(Set<PosixFilePermission> permissions) {
        int mode = 0;
        for (PosixFilePermission permission : permissions) {
            mode |= 0400 >> java.util.Objects.requireNonNull(permission).ordinal();
        }
        return mode;
    }
}
