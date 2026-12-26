package java.nio.file;

import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.Set;
import brolga.internal.NativeFiles;

class UnixDirectoryStream implements SecureDirectoryStream<Path> {
    private final Path dir;
    private final Filter<? super Path> filter;
    private final long handle;
    private boolean closed;
    private boolean iterated;

    UnixDirectoryStream(Path dir, Filter<? super Path> filter) throws IOException {
        this.dir = dir;
        this.filter = filter;
        handle = NativeFiles.openDirectory(UnixPath.of(dir).systemPath());
        if (handle < 0) {
            if (handle == -NativeFiles.ENOTDIR) {
                throw new NotDirectoryException(dir.toString());
            }
            throw NativeFiles.nioException((int) -handle, dir.toString(), null);
        }
    }

    private UnixDirectoryStream(Path dir, long handle) {
        this.dir = dir;
        this.filter = entry -> true;
        this.handle = handle;
    }

    private void checkOpen() {
        if (closed) {
            throw new ClosedDirectoryStreamException();
        }
    }

    private static byte[] name(Path path) {
        return NativeFiles.path(UnixPath.of(path).toString());
    }

    private static boolean follow(LinkOption[] options) {
        // List.of refuses a null array and a null element wherever it stands, as the JVM does
        // (FlaggedFacts "NOFOLLOW, null").
        return !List.of(options).contains(LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public SecureDirectoryStream<Path> newDirectoryStream(Path path, LinkOption... options) throws IOException {
        byte[] bytes = name(path);
        boolean follow = follow(options);
        checkOpen();
        Path childPath = dir.resolve(path);
        long child = NativeFiles.openDirectoryAt(handle, bytes, follow ? 0 : 1);
        if (child < 0) {
            if (child == -NativeFiles.ENOTDIR) {
                throw new NotDirectoryException(path.toString());
            }
            throw NativeFiles.nioException((int) -child, path.toString(), null);
        }
        return new UnixDirectoryStream(childPath, child);
    }

    @Override
    public void deleteFile(Path path) throws IOException {
        byte[] bytes = name(path);
        checkOpen();
        int rc = NativeFiles.removeAt(handle, bytes, 0);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
    }

    @Override
    public void deleteDirectory(Path path) throws IOException {
        byte[] bytes = name(path);
        checkOpen();
        int rc = NativeFiles.removeAt(handle, bytes, 1);
        if (rc == -NativeFiles.ENOTEMPTY) {
            throw new DirectoryNotEmptyException(null);
        }
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
    }

    @Override
    public void move(Path srcpath, SecureDirectoryStream<Path> targetdir, Path targetpath) throws IOException {
        byte[] source = name(srcpath);
        Objects.requireNonNull(targetdir);
        byte[] destination = name(targetpath);
        if (!(targetdir instanceof UnixDirectoryStream target)) {
            throw new ProviderMismatchException();
        }
        checkOpen();
        target.checkOpen();
        int rc = NativeFiles.moveAt(handle, source, target.handle, destination);
        if (rc == -NativeFiles.EXDEV) {
            throw new AtomicMoveNotSupportedException(srcpath.toString(), targetpath.toString(),
                    NativeFiles.message(-rc));
        }
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, srcpath.toString(), targetpath.toString());
        }
    }

    @Override
    public <V extends FileAttributeView> V getFileAttributeView(Class<V> type) {
        return view(null, type, true);
    }

    @Override
    public <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type, LinkOption... options) {
        name(path);
        return view(path, type, follow(options));
    }

    /** The views of a file below an open folder. The owner view and the posix view are one kind. */
    private enum ViewKind {
        BASIC, POSIX;

        /** The kind that a request for {@code type} gets, or null when it gets none. */
        static ViewKind askedFor(Class<?> type) {
            if (type == PosixFileAttributeView.class || type == FileOwnerAttributeView.class) {
                return POSIX;
            }
            return Objects.requireNonNull(type) == BasicFileAttributeView.class ? BASIC : null;
        }
    }

    /** A view of {@code kind} on {@code path} below this folder, or on the folder for a null path. */
    private BasicFileAttributeView bind(ViewKind kind, Path path, boolean follow) {
        return kind == ViewKind.BASIC ? new SecureBasicView(path, follow) : new SecurePosixView(path, follow);
    }

    private <V extends FileAttributeView> V view(Path path, Class<V> type, boolean follow) {
        ViewKind kind = ViewKind.askedFor(type);
        return kind == null ? null : type.cast(bind(kind, path, follow));
    }

    private class SecureBasicView implements BasicFileAttributeView {
        final Path path;
        final boolean follow;

        SecureBasicView(Path path, boolean follow) {
            this.path = path;
            this.follow = follow;
        }

        byte[] pathBytes() {
            return path == null ? null : UnixDirectoryStream.name(path);
        }

        @Override
        public String name() {
            return "basic";
        }

        StatAttributes stat() throws IOException {
            checkOpen();
            long[] values = new long[NativeFiles.ATTR_SLOTS];
            int rc = NativeFiles.attributesAt(handle, pathBytes(), follow ? 1 : 0, values);
            if (rc < 0) {
                throw NativeFiles.nioException(-rc, path == null ? dir.toString() : path.toString(), null);
            }
            return new StatAttributes(values);
        }

        @Override
        public BasicFileAttributes readAttributes() throws IOException {
            return new StatAttributes.Basic(stat());
        }

        @Override
        public void setTimes(FileTime modified, FileTime accessed, FileTime created) throws IOException {
            checkOpen();
            SecureAttributeChanges.setTimes(handle, pathBytes(), follow, modified, accessed, path);
        }
    }

    private final class SecurePosixView extends SecureBasicView implements PosixFileAttributeView {
        SecurePosixView(Path path, boolean follow) {
            super(path, follow);
        }

        @Override
        public String name() {
            return "posix";
        }

        @Override
        public PosixFileAttributes readAttributes() throws IOException {
            return stat();
        }

        @Override
        public UserPrincipal getOwner() throws IOException {
            return readAttributes().owner();
        }

        @Override
        public void setPermissions(Set<PosixFilePermission> permissions) throws IOException {
            checkOpen();
            int mode = StatAttributes.bits(permissions);

            // The set is the caller's, and iterating it can close this stream.
            checkOpen();

            // Here alone an empty path means the open folder itself, unless links are not followed.
            boolean self = follow && path != null && path.toString().isEmpty();
            SecureAttributeChanges.setPermissions(handle, self ? null : pathBytes(), follow, mode, path);
        }

        @Override
        public void setOwner(UserPrincipal owner) throws IOException {
            int user = SecureAttributeChanges.user(owner);
            checkOpen();
            SecureAttributeChanges.setOwnership(handle, pathBytes(), follow, user, -1, path);
        }

        @Override
        public void setGroup(GroupPrincipal group) throws IOException {
            int id = SecureAttributeChanges.group(group);
            checkOpen();
            SecureAttributeChanges.setOwnership(handle, pathBytes(), follow, -1, id, path);
        }
    }

    @Override
    public Iterator<Path> iterator() {
        if (closed) {
            throw new IllegalStateException("Directory stream is closed");
        }
        if (iterated) {
            throw new IllegalStateException("Iterator already obtained");
        }
        iterated = true;
        return new Entries();
    }

    /** The entries the filter accepts, read one ahead. A closed stream reads no more. */
    private final class Entries implements Iterator<Path> {
        private Path ahead;
        private boolean exhausted;

        @Override
        public boolean hasNext() {
            while (ahead == null && !exhausted && !closed) {
                int[] errno = new int[1];
                String name = NativeFiles.directoryName(handle, errno);
                if (name != null) {
                    offer(dir.resolve(name));
                } else if (errno[0] == 0) {
                    exhausted = true;
                } else {
                    throw new DirectoryIteratorException(errno[0] == NativeFiles.EILSEQ
                            ? Files.undecodableName(dir)
                            : NativeFiles.nioException(errno[0], dir.toString(), null));
                }
            }
            return ahead != null;
        }

        private void offer(Path entry) {
            try {
                if (filter.accept(entry)) {
                    ahead = entry;
                }
            } catch (IOException e) {
                throw new DirectoryIteratorException(e);
            }
        }

        @Override
        public Path next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            Path entry = ahead;
            ahead = null;
            return entry;
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException();
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            NativeFiles.closeDirectory(handle);
        }
    }
}
