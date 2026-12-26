package java.nio.file;

import java.io.IOException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import brolga.internal.NativeFiles;

/**
 * Walks a tree depth first and reports it to a {@link FileVisitor}. A directory is opened before
 * {@code preVisitDirectory} and read whole after it, so what that callback removes or adds is seen
 * as on the JVM. No directory stays open between the later callbacks.
 */
final class TreeWalk {
    /** A directory being walked: its entries and how many have been visited. */
    private static final class Level {
        final Path directory;
        final long device;
        final long inode;
        final List<Path> entries;
        /** Why the entries could not be read, for {@code postVisitDirectory}. Null if they were. */
        final IOException failure;
        int next;

        Level(Path directory, StatAttributes attributes, List<Path> entries, IOException failure) {
            this.directory = directory;
            this.device = attributes.device();
            this.inode = attributes.inode();
            this.entries = entries;
            this.failure = failure;
        }

        void skipRemaining() {
            next = entries.size();
        }
    }

    private final FileVisitor<? super Path> visitor;
    private final boolean follow;
    private final int maxDepth;
    private final ArrayList<Level> levels = new ArrayList<>();

    private TreeWalk(FileVisitor<? super Path> visitor, boolean follow, int maxDepth) {
        this.visitor = visitor;
        this.follow = follow;
        this.maxDepth = maxDepth;
    }

    static void walk(Path start, boolean follow, int maxDepth, FileVisitor<? super Path> visitor)
            throws IOException {
        new TreeWalk(visitor, follow, maxDepth).run(start);
    }

    private static FileVisitResult checked(FileVisitResult result) {
        return Objects.requireNonNull(result);
    }

    private void run(Path start) throws IOException {
        FileVisitResult result = enter(start);
        while (result != FileVisitResult.TERMINATE && !levels.isEmpty()) {
            Level level = levels.get(levels.size() - 1);
            if (level.next < level.entries.size()) {
                result = enter(level.entries.get(level.next++));
                if (result == FileVisitResult.SKIP_SIBLINGS) {
                    level.skipRemaining();
                }
            } else {
                levels.remove(levels.size() - 1);
                // A post-visit result of SKIP_SIBLINGS or SKIP_SUBTREE continues like CONTINUE.
                result = checked(visitor.postVisitDirectory(level.directory, level.failure));
            }
        }
    }

    /**
     * Visits one path. Returns what to do next, except that it returns null after starting a
     * directory, whose entries then come first.
     */
    private FileVisitResult enter(Path path) throws IOException {
        StatAttributes attributes;
        try {
            attributes = read(path);
        } catch (IOException e) {
            return checked(visitor.visitFileFailed(path, e));
        }
        if (!attributes.isDirectory() || levels.size() >= maxDepth) {
            return checked(visitor.visitFile(path, new StatAttributes.Basic(attributes)));
        }
        if (follow) {
            for (Level ancestor : levels) {
                if (ancestor.device == attributes.device() && ancestor.inode == attributes.inode()) {
                    return checked(visitor.visitFileFailed(path, new FileSystemLoopException(path.toString())));
                }
            }
        }
        long handle;
        try {
            handle = Files.openEntries(path);
        } catch (IOException e) {
            return checked(visitor.visitFileFailed(path, e));
        }
        FileVisitResult result;
        try {
            result = checked(visitor.preVisitDirectory(path, new StatAttributes.Basic(attributes)));
        } catch (Throwable thrown) {
            NativeFiles.closeDirectory(handle);
            throw thrown;
        }
        if (result != FileVisitResult.CONTINUE) {
            NativeFiles.closeDirectory(handle);
            return result == FileVisitResult.SKIP_SUBTREE ? FileVisitResult.CONTINUE : result;
        }
        List<Path> entries = List.of();
        IOException failure = null;
        try {
            entries = Files.readEntries(path, handle);
        } catch (IOException e) {
            failure = e;
        }
        levels.add(new Level(path, attributes, entries, failure));
        return null;
    }

    /** The attributes of a path; a link whose target cannot be read is read as the link. */
    private StatAttributes read(Path path) throws IOException {
        if (!follow) {
            return StatAttributes.read(path, false);
        }
        long[] values = new long[NativeFiles.ATTR_SLOTS];
        byte[] name = UnixPath.of(path).systemPath();
        int rc = NativeFiles.status(name, true, values);
        if (rc < 0) {
            rc = NativeFiles.status(name, false, values);
        }
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        return new StatAttributes(values);
    }
}
