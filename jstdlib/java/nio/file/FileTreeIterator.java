package java.nio.file;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import brolga.internal.NativeFiles;

/**
 * The files under a starting path, depth first, each directory before its entries. No descriptor
 * stays open between elements, so a walk that is never closed costs nothing.
 *
 * <p>A directory is opened when the walk reaches it, to fail there as on the JVM, and read when its
 * first entry is asked for, so what is removed from a directory just returned is not listed. It is
 * opened again by its path then. When the path no longer leads to the same directory it lists as
 * empty, where the JVM, which holds it open, reports the entries of one that was renamed.
 */
final class FileTreeIterator implements Iterator<Path> {
    /** A directory being walked, and how far. */
    private static final class Level {
        private final Path directory;
        final long device;
        final long inode;
        private List<Path> entries;
        int next;

        Level(Path directory, long[] attributes) {
            this.directory = directory;
            this.device = attributes[NativeFiles.ATTR_DEVICE];
            this.inode = attributes[NativeFiles.ATTR_INODE];
        }

        /** The entries, read at the first call. After a failure to read them there are none. */
        List<Path> entries() throws IOException {
            if (entries == null) {
                entries = List.of();
                entries = read();
            }
            return entries;
        }

        private List<Path> read() throws IOException {
            long handle;
            try {
                handle = Files.openEntries(directory);
            } catch (NoSuchFileException | NotDirectoryException gone) {
                return List.of();
            }
            long[] now = new long[NativeFiles.ATTR_SLOTS];
            int rc = NativeFiles.attributesAt(handle, null, 0, now);
            if (rc == 0 && now[NativeFiles.ATTR_DEVICE] == device && now[NativeFiles.ATTR_INODE] == inode) {
                return Files.readEntries(directory, handle);
            }
            NativeFiles.closeDirectory(handle);
            if (rc < 0) {
                throw NativeFiles.nioException(-rc, directory.toString(), null);
            }
            return List.of();
        }
    }

    private final int maxDepth;
    private final boolean follow;
    private final ArrayList<Level> levels = new ArrayList<>();
    private Path pending;
    private StatAttributes pendingAttributes;
    private StatAttributes lastAttributes;
    private boolean closed;

    /** Reads the starting path now, so that a missing or unreadable one fails here. */
    FileTreeIterator(Path start, int maxDepth, boolean follow) throws IOException {
        this.maxDepth = maxDepth;
        this.follow = follow;
        this.pending = visit(start);
    }

    /** Returns {@code path}, after making sure it opens if it is a directory to go into. */
    private Path visit(Path path) throws IOException {
        int depth = levels.size();
        byte[] name = UnixPath.of(path).systemPath();
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        int rc = NativeFiles.status(name, follow, attributes);
        // A link whose target cannot be read is reported as the link.
        if (follow && rc < 0) {
            rc = NativeFiles.status(name, false, attributes);
        }
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        pendingAttributes = new StatAttributes(attributes);
        if (attributes[NativeFiles.ATTR_KIND] != NativeFiles.KIND_DIRECTORY || depth >= maxDepth) {
            return path;
        }
        if (follow) {
            for (Level level : levels) {
                if (level.device == attributes[NativeFiles.ATTR_DEVICE]
                        && level.inode == attributes[NativeFiles.ATTR_INODE]) {
                    throw new FileSystemLoopException(path.toString());
                }
            }
        }
        NativeFiles.closeDirectory(Files.openEntries(path));
        levels.add(new Level(path, attributes));
        return path;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException();
        }
    }

    @Override
    public boolean hasNext() {
        ensureOpen();
        while (pending == null && !levels.isEmpty()) {
            Level level = levels.get(levels.size() - 1);
            try {
                List<Path> entries = level.entries();
                if (level.next == entries.size()) {
                    levels.remove(levels.size() - 1);
                    continue;
                }
                pending = visit(entries.get(level.next++));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return pending != null;
    }

    @Override
    public Path next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        Path path = pending;
        lastAttributes = pendingAttributes;
        pending = null;
        return path;
    }

    /** The attributes read for the path {@link #next} returned last. */
    BasicFileAttributes attributes() {
        return new StatAttributes.Basic(lastAttributes);
    }

    void close() {
        closed = true;
        levels.clear();
    }
}
