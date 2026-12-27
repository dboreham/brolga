package java.nio.file;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnmappableCharacterException;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.nio.file.spi.FileTypeDetector;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import brolga.internal.NativeFiles;
import brolga.internal.Pieces;
import brolga.internal.StartDirectory;
import brolga.internal.StartupProperties;

/**
 * File operations on the host file system. Failures throw the {@code java.nio.file} exception the
 * JVM throws for the same {@code errno}.
 */
public final class Files {
    private Files() {
    }

    /** How to open a file: the native flags, and whether the name is removed once it is open. */
    private static final class Opening {
        final int flags;
        final boolean deleteOnClose;

        Opening(int flags, boolean deleteOnClose) {
            this.flags = flags;
            this.deleteOnClose = deleteOnClose;
        }
    }

    /**
     * The JVM's reading of open options for a stream. A write stream always opens for writing, and
     * with no options creates or truncates; a read stream ignores the options that create or
     * truncate.
     */
    private static Opening opening(OpenOption[] options, boolean forWrite) {
        boolean read = false;
        boolean write = false;
        boolean append = false;
        boolean truncate = false;
        boolean create = false;
        boolean createNew = false;
        boolean deleteOnClose = false;
        int extra = 0;
        // Before looking at anything else, an input stream rejects the first WRITE or APPEND and
        // an output stream rejects READ.
        for (OpenOption option : options) {
            if (!forWrite && (option == StandardOpenOption.WRITE || option == StandardOpenOption.APPEND)) {
                throw new UnsupportedOperationException("'" + option + "' not allowed");
            }
            if (forWrite && option == StandardOpenOption.READ) {
                throw new IllegalArgumentException("READ not allowed");
            }
        }
        for (OpenOption option : options) {
            if (option == StandardOpenOption.READ) {
                read = true;
            } else if (option == StandardOpenOption.WRITE) {
                write = true;
            } else if (option == StandardOpenOption.APPEND) {
                append = true;
            } else if (option == StandardOpenOption.TRUNCATE_EXISTING) {
                truncate = true;
            } else if (option == StandardOpenOption.CREATE) {
                create = true;
            } else if (option == StandardOpenOption.CREATE_NEW) {
                createNew = true;
            } else if (option == StandardOpenOption.DELETE_ON_CLOSE) {
                // As on the JVM, the file is opened without following a final symbolic link.
                deleteOnClose = true;
                extra |= NativeFiles.NOFOLLOW;
            } else if (option == StandardOpenOption.SYNC) {
                extra |= NativeFiles.SYNC;
            } else if (option == StandardOpenOption.DSYNC) {
                extra |= NativeFiles.DSYNC;
            } else if (option == LinkOption.NOFOLLOW_LINKS) {
                extra |= NativeFiles.NOFOLLOW;
            } else if (option == StandardOpenOption.SPARSE) {
                // Linux files are sparse whenever a write skips a range; there is nothing to ask for.
            } else if (option == null) {
                throw new NullPointerException();
            } else {
                throw new UnsupportedOperationException(option + " not supported");
            }
        }
        int flags = extra;
        if (forWrite) {
            if (read) {
                throw new IllegalArgumentException("READ not allowed");
            }
            if (options.length == 0) {
                truncate = true;
                create = true;
            }
            if (append && truncate) {
                throw new IllegalArgumentException("APPEND + TRUNCATE_EXISTING not allowed");
            }
            flags |= NativeFiles.WRITE;
            flags |= append ? NativeFiles.APPEND : 0;
            flags |= truncate ? NativeFiles.TRUNCATE : 0;
            flags |= createNew ? NativeFiles.CREATE_NEW : create ? NativeFiles.CREATE : 0;
        } else {
            flags |= NativeFiles.READ;
        }
        return new Opening(flags, deleteOnClose);
    }

    /**
     * Opens the file. With DELETE_ON_CLOSE the name is removed as soon as the open succeeds, as the
     * JVM does on Linux, so the stream keeps the file's contents and closing it touches no name.
     */
    private static int open(Path path, Opening opening) throws IOException {
        byte[] name = UnixPath.of(path).systemPath();
        int fd = NativeFiles.open(name, opening.flags);
        if (fd == -NativeFiles.ELOOP && (opening.flags & NativeFiles.NOFOLLOW) != 0) {
            throw new IOException(NativeFiles.message(NativeFiles.ELOOP) + " (NOFOLLOW_LINKS specified)");
        }
        if (fd < 0) {
            throw NativeFiles.nioException(-fd, path.toString(), null);
        }
        if (opening.deleteOnClose) {
            NativeFiles.remove(name, 0);
        }
        return fd;
    }

    public static InputStream newInputStream(Path path, OpenOption... options) throws IOException {
        return new DescriptorStreams.Input(open(path, opening(options, false)));
    }

    public static OutputStream newOutputStream(Path path, OpenOption... options) throws IOException {
        return new DescriptorStreams.Output(open(path, opening(options, true)));
    }

    public static byte[] readAllBytes(Path path) throws IOException {
        try (InputStream in = newInputStream(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    public static String readString(Path path) throws IOException {
        return readString(path, StandardCharsets.UTF_8);
    }

    public static String readString(Path path, Charset cs) throws IOException {
        Objects.requireNonNull(cs);
        byte[] bytes = readAllBytes(path);
        try {
            return cs.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (MalformedInputException e) {
            if (!cs.equals(StandardCharsets.UTF_8)) {
                throw e;
            }
            ByteBuffer in = ByteBuffer.wrap(bytes);
            cs.newDecoder().decode(in, CharBuffer.allocate(bytes.length), true);
            throw new MalformedInputException(wholeStringLength(bytes, in.position()));
        }
    }

    /**
     * The length {@code readString} reports for malformed UTF-8 at {@code at}, which is not the
     * decoder's: that of the whole sequence the lead byte announces where the file holds it, and
     * otherwise mostly 1 (fixture FileStreamDevices).
     */
    private static int wholeStringLength(byte[] bytes, int at) {
        int lead = bytes[at] & 0xff;
        int left = bytes.length - at;
        if (lead >= 0xe0 && lead <= 0xef) {
            if (left >= 3) {
                return 3;
            }
            if (left == 2) {
                int second = bytes[at + 1] & 0xff;
                boolean continues = (second & 0xc0) == 0x80 && (lead != 0xe0 || second >= 0xa0);
                return continues ? 1 : 2;
            }
        }
        return lead >= 0xf0 && lead <= 0xf7 && left >= 4 ? 4 : 1;
    }

    public static BufferedReader newBufferedReader(Path path) throws IOException {
        return newBufferedReader(path, StandardCharsets.UTF_8);
    }

    public static BufferedReader newBufferedReader(Path path, Charset cs) throws IOException {
        return new BufferedReader(decoding(path, cs));
    }

    /** The characters of a file, rejecting bytes that {@code cs} cannot decode. */
    private static InputStreamReader decoding(Path path, Charset cs) throws IOException {
        CharsetDecoder decoder = cs.newDecoder();
        InputStream in = newInputStream(path);
        try {
            return new InputStreamReader(in, decoder);
        } catch (RuntimeException | Error e) {
            in.close();
            throw e;
        }
    }

    public static List<String> readAllLines(Path path) throws IOException {
        return readAllLines(path, StandardCharsets.UTF_8);
    }

    public static List<String> readAllLines(Path path, Charset cs) throws IOException {
        try (BufferedReader reader = newBufferedReader(path, cs)) {
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            return lines;
        }
    }

    public static BufferedWriter newBufferedWriter(Path path, OpenOption... options) throws IOException {
        return newBufferedWriter(path, StandardCharsets.UTF_8, options);
    }

    /** Every argument is checked and the encoder built before the file is opened. */
    public static BufferedWriter newBufferedWriter(Path path, Charset cs, OpenOption... options)
            throws IOException {
        CharsetEncoder encoder = cs.newEncoder();
        OutputStream out = newOutputStream(path, options);
        try {
            return new BufferedWriter(new OutputStreamWriter(out, encoder));
        } catch (RuntimeException | Error e) {
            out.close();
            throw e;
        }
    }

    public static Path write(Path path, byte[] bytes, OpenOption... options) throws IOException {
        Objects.requireNonNull(bytes);
        try (OutputStream out = newOutputStream(path, options)) {
            out.write(bytes, 0, bytes.length);
        }
        return path;
    }

    public static Path write(Path path, Iterable<? extends CharSequence> lines, OpenOption... options)
            throws IOException {
        return write(path, lines, StandardCharsets.UTF_8, options);
    }

    public static Path write(Path path, Iterable<? extends CharSequence> lines, Charset cs,
            OpenOption... options) throws IOException {
        Objects.requireNonNull(lines);
        try (BufferedWriter writer = newBufferedWriter(path, cs, options)) {
            for (CharSequence line : lines) {
                writer.append(line);
                writer.newLine();
            }
        }
        return path;
    }

    public static Path writeString(Path path, CharSequence csq, OpenOption... options) throws IOException {
        return writeString(path, csq, StandardCharsets.UTF_8, options);
    }

    public static Path writeString(Path path, CharSequence csq, Charset cs, OpenOption... options)
            throws IOException {
        // As on the JVM, the sequence is read once, through toString, before anything is opened.
        String text = csq.toString();
        ByteBuffer encoded;
        try {
            encoded = cs.newEncoder().encode(CharBuffer.wrap(text));
        } catch (MalformedInputException e) {
            // For UTF-8 and ISO-8859-1 the JVM reports a lone surrogate as unmappable; for every
            // other charset as malformed.
            if (cs == StandardCharsets.UTF_8 || cs == StandardCharsets.ISO_8859_1) {
                throw new UnmappableCharacterException(e.getInputLength());
            }
            throw e;
        }
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        return write(path, bytes, options);
    }

    /**
     * The lines of a UTF-8 file, read as the stream asks for them. The file closes when the stream
     * is closed or its last line is read. Nothing else closes it.
     */
    public static Stream<String> lines(Path path) throws IOException {
        return lines(path, StandardCharsets.UTF_8);
    }

    public static Stream<String> lines(Path path, Charset cs) throws IOException {
        BufferedReader reader = new ClosingAtEnd(decoding(path, cs));
        return reader.lines().onClose(() -> {
            try {
                reader.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** A reader that closes itself after the last line, for a stream that may never be closed. */
    private static final class ClosingAtEnd extends BufferedReader {
        private boolean ended;

        ClosingAtEnd(Reader in) {
            super(in);
        }

        @Override
        public String readLine() throws IOException {
            if (ended) {
                return null;
            }
            String line = super.readLine();
            if (line == null) {
                ended = true;
                close();
            }
            return line;
        }
    }

    public static Path copy(Path source, Path target, CopyOption... options) throws IOException {
        return FileCopying.copy(source, target, options);
    }

    public static long copy(InputStream in, Path target, CopyOption... options) throws IOException {
        return FileCopying.copy(in, target, options);
    }

    public static long copy(Path source, OutputStream out) throws IOException {
        Objects.requireNonNull(out);
        try (InputStream in = newInputStream(source)) {
            return in.transferTo(out);
        }
    }

    public static Path move(Path source, Path target, CopyOption... options) throws IOException {
        return FileCopying.move(source, target, options);
    }

    public static Path createFile(Path path, FileAttribute<?>... attrs) throws IOException {
        int fd = NativeFiles.create(UnixPath.of(path).systemPath(), initialMode(attrs, 0666));
        if (fd < 0) {
            throw NativeFiles.nioException(-fd, path.toString(), null);
        }
        NativeFiles.close(fd);
        return path;
    }


    /**
     * Creates a file or directory in {@code dir} under a name nothing else has, readable by its
     * owner only. The creation itself fails on a taken name, and then another name is tried.
     */
    private static Path createTemporary(Path dir, String prefix, String suffix, boolean directory,
            FileAttribute<?>[] attrs) throws IOException {
        int mode = initialMode(attrs, directory ? 0700 : 0600);
        while (true) {
            Path name = Path.of(prefix + Long.toUnsignedString(NativeFiles.randomLong()) + suffix);
            if (name.getParent() != null) {
                throw new IllegalArgumentException("Invalid prefix or suffix");
            }
            Path path = dir.resolve(name);
            int rc = directory ? NativeFiles.mkdirWithMode(UnixPath.of(path).systemPath(), mode)
                    : NativeFiles.create(UnixPath.of(path).systemPath(), mode);
            if (rc >= 0) {
                if (!directory) {
                    NativeFiles.close(rc);
                }
                return path;
            }
            if (rc != -NativeFiles.EEXIST) {
                throw NativeFiles.nioException(-rc, path.toString(), null);
            }
        }
    }

    public static Path createTempFile(Path dir, String prefix, String suffix, FileAttribute<?>... attrs)
            throws IOException {
        Objects.requireNonNull(dir);
        return createTemporary(dir, prefix == null ? "" : prefix, suffix == null ? ".tmp" : suffix, false, attrs);
    }

    public static Path createTempFile(String prefix, String suffix, FileAttribute<?>... attrs)
            throws IOException {
        return createTempFile(Path.of(StartupProperties.temporaryDirectory()), prefix, suffix, attrs);
    }

    public static Path createTempDirectory(Path dir, String prefix, FileAttribute<?>... attrs) throws IOException {
        Objects.requireNonNull(dir);
        return createTemporary(dir, prefix == null ? "" : prefix, "", true, attrs);
    }

    public static Path createTempDirectory(String prefix, FileAttribute<?>... attrs) throws IOException {
        return createTempDirectory(Path.of(StartupProperties.temporaryDirectory()), prefix, attrs);
    }

    public static FileTime getLastModifiedTime(Path path, LinkOption... options) throws IOException {
        boolean follow = true;
        for (LinkOption option : options) {
            if (Objects.requireNonNull(option) == LinkOption.NOFOLLOW_LINKS) {
                follow = false;
            }
        }
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        int rc = NativeFiles.status(UnixPath.of(path).systemPath(), follow, attributes);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        return FileTime.__jrtOfFile(attributes[NativeFiles.ATTR_MODIFIED_SECONDS],
                attributes[NativeFiles.ATTR_MODIFIED_NANOS]);
    }

    /**
     * Every file under {@code start} and {@code start} itself. The stream holds no descriptor
     * between elements.
     */
    public static Stream<Path> walk(Path start, int maxDepth, FileVisitOption... options) throws IOException {
        boolean follow = false;
        for (FileVisitOption option : options) {
            Objects.requireNonNull(option);
            follow = true;
        }
        if (maxDepth < 0) {
            throw new IllegalArgumentException("'maxDepth' is negative");
        }
        FileTreeIterator walk = new FileTreeIterator(start, maxDepth, follow);
        return Stream.<Path>__jrtFromIterator(() -> walk, Spliterator.DISTINCT).onClose(walk::close);
    }

    public static Stream<Path> walk(Path start, FileVisitOption... options) throws IOException {
        return walk(start, Integer.MAX_VALUE, options);
    }

    private static int stat(Path path, LinkOption[] options, long[] out) {
        boolean follow = true;
        for (LinkOption option : options) {
            if (option == LinkOption.NOFOLLOW_LINKS) {
                follow = false;
            }
        }
        return NativeFiles.stat(UnixPath.of(path).systemPath(), follow ? 1 : 0, out);
    }

    public static boolean exists(Path path, LinkOption... options) {
        return stat(path, options, new long[3]) == 0;
    }

    public static boolean notExists(Path path, LinkOption... options) {
        int rc = stat(path, options, new long[3]);
        return rc == -NativeFiles.ENOENT || rc == -NativeFiles.ENOTDIR;
    }

    public static boolean isDirectory(Path path, LinkOption... options) {
        long[] st = new long[3];
        return stat(path, options, st) == 0 && st[NativeFiles.STAT_KIND] == NativeFiles.KIND_DIRECTORY;
    }

    public static boolean isRegularFile(Path path, LinkOption... options) {
        long[] st = new long[3];
        return stat(path, options, st) == 0 && st[NativeFiles.STAT_KIND] == NativeFiles.KIND_FILE;
    }

    public static long size(Path path) throws IOException {
        long[] st = new long[3];
        int rc = stat(path, new LinkOption[0], st);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path.toString(), null);
        }
        return st[NativeFiles.STAT_SIZE];
    }

    /**
     * The mode the initial attributes give a new file, or {@code defaultMode} when they give none.
     * Every attribute is checked before anything is created; the last permissions win.
     */
    private static int initialMode(FileAttribute<?>[] attrs, int defaultMode) {
        int mode = defaultMode;
        for (FileAttribute<?> attribute : attrs) {
            mode = StatAttributes.initialBits(attribute);
        }
        return mode;
    }

    public static Path createDirectory(Path dir, FileAttribute<?>... attrs) throws IOException {
        int rc = NativeFiles.mkdirWithMode(UnixPath.of(dir).systemPath(), initialMode(attrs, 0777));
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, dir.toString(), null);
        }
        return dir;
    }

    public static Path createDirectories(Path dir, FileAttribute<?>... attrs) throws IOException {
        UnixPath given = UnixPath.of(dir);
        // Read before anything is made, so that a refused attribute leaves nothing behind.
        int mode = initialMode(attrs, 0777);
        long[] seen = new long[NativeFiles.ATTR_SLOTS];
        // A redirected start folder may be missing too, and is then made like any other parent
        // (FilesCreateStartProbe, "user.dir names no folder").
        Path path = StartDirectory.redirected() ? given.toAbsolutePath() : given;
        if (look(path, seen) == 0) {
            if (seen[NativeFiles.ATTR_KIND] != NativeFiles.KIND_DIRECTORY) {
                throw new FileAlreadyExistsException(dir.toString());
            }
            return dir;
        }
        Path there = parentThere(path, seen);
        // Among the missing names "." is nothing and ".." takes back the name before it
        // (FilesCreateLevelsProbe, "a/./..", "f/x/../y").
        Path missing = (there == null ? path : path.subpath(there.getNameCount(), path.getNameCount()))
                .normalize();
        if (missing.toString().isEmpty()) {
            // Nothing is left to make, so what was found is the answer ("f/.", "f/x/..").
            if (there != null && there.getNameCount() > 0
                    && seen[NativeFiles.ATTR_KIND] != NativeFiles.KIND_DIRECTORY) {
                throw new FileAlreadyExistsException(there.toAbsolutePath().toString());
            }
            return dir;
        }
        for (Path name : missing) {
            there = there == null ? name : there.resolve(name);
            int rc = NativeFiles.mkdirWithMode(UnixPath.of(there).systemPath(), mode);
            if (rc == -NativeFiles.EEXIST) {
                // Another program's folder will do, and so does one that ".." leads back to.
                if (look(there, seen) != 0 || seen[NativeFiles.ATTR_KIND] != NativeFiles.KIND_DIRECTORY) {
                    // The argument keeps its own text and a parent is named in full
                    // (FilesCreateStartProbe, "d/../dangling", "d/dangling/.").
                    throw new FileAlreadyExistsException(
                            there.equals(path) ? dir.toString() : there.toAbsolutePath().toString());
                }
            } else if (rc < 0) {
                throw NativeFiles.nioException(-rc, there.toAbsolutePath().toString(), null);
            }
        }
        return dir;
    }

    /** What is at {@code path}, links followed: 0 and {@code seen} filled, or a negated errno. */
    private static int look(Path path, long[] seen) {
        return NativeFiles.status(UnixPath.of(path).systemPath(), true, seen);
    }

    /**
     * The nearest parent of {@code path} that has something at it, with that in {@code seen}. The
     * root, or null for a relative path, when every name below is missing; neither is looked at.
     */
    private static Path parentThere(Path path, long[] seen) throws IOException {
        Path parent = path.getParent();
        while (parent != null && parent.getNameCount() > 0) {
            int rc = look(parent, seen);
            if (rc == 0) {
                break;
            }
            // A missing name, or a file above it, sends the search higher. Anything else is
            // thrown for this parent (FilesCreateProbe, "loop/a/b", "none/a/b").
            if (rc != -NativeFiles.ENOENT) {
                throw NativeFiles.nioException(-rc, parent.toAbsolutePath().toString(), null);
            }
            parent = parent.getParent();
        }
        return parent;
    }

    /** Deletes the file, or the empty directory, and reports whether it existed. */
    private static boolean deleteEntry(Path path, boolean missingIsError) throws IOException {
        byte[] bytes = UnixPath.of(path).systemPath();
        long[] st = new long[3];
        int rc = NativeFiles.stat(bytes, 0, st);
        if (rc == 0) {
            rc = NativeFiles.remove(bytes, st[NativeFiles.STAT_KIND] == NativeFiles.KIND_DIRECTORY ? 1 : 0);
        }
        if (rc == 0) {
            return true;
        }
        if (rc == -NativeFiles.ENOENT && !missingIsError) {
            return false;
        }
        if (rc == -NativeFiles.EEXIST || rc == -NativeFiles.ENOTEMPTY) {
            throw new DirectoryNotEmptyException(path.toString());
        }
        throw NativeFiles.nioException(-rc, path.toString(), null);
    }

    public static void delete(Path path) throws IOException {
        deleteEntry(path, true);
    }

    public static boolean deleteIfExists(Path path) throws IOException {
        return deleteEntry(path, false);
    }

    // Attributes, links and trees.

    public static <A extends BasicFileAttributes> A readAttributes(Path path, Class<A> type, LinkOption... options)
            throws IOException {
        Objects.requireNonNull(type);
        boolean follow = AttributeStrings.follows(options);
        if (type != BasicFileAttributes.class && type != PosixFileAttributes.class) {
            throw new UnsupportedOperationException();
        }
        @SuppressWarnings("unchecked")
        A attributes = (A) (type == PosixFileAttributes.class ? StatAttributes.read(path, follow)
                : new StatAttributes.Basic(StatAttributes.read(path, follow)));
        return attributes;
    }

    public static Map<String, Object> readAttributes(Path path, String attributes, LinkOption... options)
            throws IOException {
        return AttributeStrings.read(path, attributes, options);
    }

    public static Object getAttribute(Path path, String attribute, LinkOption... options) throws IOException {
        return AttributeStrings.get(path, attribute, options);
    }

    public static Path setAttribute(Path path, String attribute, Object value, LinkOption... options)
            throws IOException {
        AttributeStrings.set(path, attribute, value, options);
        return path;
    }

    /** The view of {@code path}, or null for a view type this library does not provide. */
    public static <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type,
            LinkOption... options) {
        UnixPath.of(path);
        Objects.requireNonNull(type);
        boolean follow = AttributeStrings.follows(options);
        Object view = null;
        if (type == BasicFileAttributeView.class) {
            view = new AttributeViews.Basic(path, follow);
        } else if (type == PosixFileAttributeView.class) {
            view = new AttributeViews.Posix(path, follow);
        } else if (type == FileOwnerAttributeView.class) {
            view = new AttributeViews.Owner(path, follow);
        }
        @SuppressWarnings("unchecked")
        V result = (V) view;
        return result;
    }

    public static Set<PosixFilePermission> getPosixFilePermissions(Path path, LinkOption... options)
            throws IOException {
        return readAttributes(path, PosixFileAttributes.class, options).permissions();
    }

    public static Path setPosixFilePermissions(Path path, Set<PosixFilePermission> perms) throws IOException {
        Objects.requireNonNull(path);
        AttributeViews.setPermissions(path, true, perms);
        return path;
    }

    public static UserPrincipal getOwner(Path path, LinkOption... options) throws IOException {
        return readAttributes(path, PosixFileAttributes.class, options).owner();
    }

    public static Path setOwner(Path path, UserPrincipal owner) throws IOException {
        Objects.requireNonNull(path);
        AttributeViews.setOwner(path, true, owner);
        return path;
    }

    public static Path setLastModifiedTime(Path path, FileTime time) throws IOException {
        Objects.requireNonNull(time);
        Objects.requireNonNull(path);
        AttributeViews.setTimes(path, true, time, null, null);
        return path;
    }

    public static boolean isSymbolicLink(Path path) {
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        return NativeFiles.status(UnixPath.of(path).systemPath(), false, attributes) == 0
                && attributes[NativeFiles.ATTR_KIND] == NativeFiles.KIND_SYMLINK;
    }

    private static boolean accessible(Path path, int mode) {
        return NativeFiles.access(UnixPath.of(path).systemPath(), mode) == 0;
    }

    public static boolean isReadable(Path path) {
        return accessible(path, NativeFiles.ACCESS_READ);
    }

    public static boolean isWritable(Path path) {
        return accessible(path, NativeFiles.ACCESS_WRITE);
    }

    public static boolean isExecutable(Path path) {
        return accessible(path, NativeFiles.ACCESS_EXECUTE);
    }

    /** Whether the last name of the path starts with a dot. */
    public static boolean isHidden(Path path) throws IOException {
        Path name = UnixPath.of(path).getFileName();
        return name != null && name.toString().startsWith(".");
    }

    public static boolean isSameFile(Path path, Path path2) throws IOException {
        if (UnixPath.of(path).equals(path2)) {
            return true;
        }
        if (!(Objects.requireNonNull(path2) instanceof UnixPath)) {
            return false;
        }
        return StatAttributes.readExact(path, true).isSameFile(StatAttributes.readExact(path2, true));
    }

    public static Path createSymbolicLink(Path link, Path target, FileAttribute<?>... attrs) throws IOException {
        Objects.requireNonNull(link);
        Objects.requireNonNull(target);
        if (attrs.length > 0) {
            initialMode(attrs, 0);
            throw new UnsupportedOperationException("Initial file attributes not supported when creating symbolic link");
        }
        // The empty path stays empty here, where other calls take it as the working directory.
        int rc = NativeFiles.symlink(NativeFiles.path(UnixPath.of(target).toString()), UnixPath.of(link).systemPath());
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, link.toString(), null);
        }
        return link;
    }

    public static Path createLink(Path link, Path existing) throws IOException {
        Objects.requireNonNull(link);
        Objects.requireNonNull(existing);
        int rc = NativeFiles.link(UnixPath.of(existing).systemPath(), UnixPath.of(link).systemPath());
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, link.toString(), existing.toString());
        }
        return link;
    }

    public static Path readSymbolicLink(Path link) throws IOException {
        int[] errno = new int[1];
        byte[] target = NativeFiles.linkTarget(UnixPath.of(link).systemPath(), errno);
        if (target == null) {
            if (errno[0] == NativeFiles.EINVAL) {
                throw new NotLinkException(link.toString());
            }
            throw NativeFiles.nioException(errno[0], link.toString(), null);
        }
        return Path.of(new String(target, 0, target.length - 1, NativeFiles.pathCharset()));
    }

    public static Path walkFileTree(Path start, Set<FileVisitOption> options, int maxDepth,
            FileVisitor<? super Path> visitor) throws IOException {
        Objects.requireNonNull(start);
        boolean follow = false;
        for (FileVisitOption option : options) {
            Objects.requireNonNull(option);
            follow = true;
        }
        if (maxDepth < 0) {
            throw new IllegalArgumentException("'maxDepth' is negative");
        }
        Objects.requireNonNull(visitor);
        TreeWalk.walk(start, follow, maxDepth, visitor);
        return start;
    }

    public static Path walkFileTree(Path start, FileVisitor<? super Path> visitor) throws IOException {
        return walkFileTree(start, Set.of(), Integer.MAX_VALUE, visitor);
    }

    /** The paths under {@code start} for which {@code matcher} holds, in the order {@link #walk} gives them. */
    public static Stream<Path> find(Path start, int maxDepth, BiPredicate<Path, BasicFileAttributes> matcher,
            FileVisitOption... options) throws IOException {
        boolean follow = false;
        for (FileVisitOption option : options) {
            Objects.requireNonNull(option);
            follow = true;
        }
        if (maxDepth < 0) {
            throw new IllegalArgumentException("'maxDepth' is negative");
        }
        Objects.requireNonNull(matcher);
        FileTreeIterator walk = new FileTreeIterator(start, maxDepth, follow);
        Iterator<Path> matches = new Iterator<>() {
            private Path ready;

            @Override
            public boolean hasNext() {
                while (ready == null && walk.hasNext()) {
                    Path path = walk.next();
                    if (matcher.test(path, walk.attributes())) {
                        ready = path;
                    }
                }
                return ready != null;
            }

            @Override
            public Path next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                Path path = ready;
                ready = null;
                return path;
            }
        };
        return Stream.<Path>__jrtFromIterator(() -> matches, 0).onClose(walk::close);
    }

    /**
     * The failure to list {@code dir} when a name in it does not decode. The JVM keeps such names
     * as raw bytes; paths here are strings, so the listing fails.
     */
    static IOException undecodableName(Path dir) {
        return new IOException(dir + ": an entry name cannot be represented as a path in the "
                + "file system's charset");
    }

    static List<Path> entries(Path dir) throws IOException {
        int[] errno = new int[1];
        String[] names = NativeFiles.listExact(UnixPath.of(dir).systemPath(), errno);
        if (names == null) {
            if (errno[0] == NativeFiles.EILSEQ) {
                throw undecodableName(dir);
            }
            if (errno[0] == NativeFiles.ENOTDIR) {
                throw new NotDirectoryException(dir.toString());
            }
            throw NativeFiles.nioException(errno[0], dir.toString(), null);
        }
        List<Path> paths = new ArrayList<>(names.length);
        for (String name : names) {
            paths.add(dir.resolve(name));
        }
        return paths;
    }

    /**
     * Opens a directory whose entries a walk asks for later, so that a missing or unreadable one
     * fails now. {@link #readEntries} or {@code NativeFiles.closeDirectory} takes the handle.
     */
    static long openEntries(Path dir) throws IOException {
        long handle = NativeFiles.openDirectory(UnixPath.of(dir).systemPath());
        if (handle == -NativeFiles.ENOTDIR) {
            throw new NotDirectoryException(dir.toString());
        }
        if (handle < 0) {
            throw NativeFiles.nioException((int) -handle, dir.toString(), null);
        }
        return handle;
    }

    /**
     * The entries the directory that {@code handle} holds open has now, in the order it returns
     * them, and closes it. The directory was {@code dir} when it was opened.
     */
    static List<Path> readEntries(Path dir, long handle) throws IOException {
        try {
            List<Path> paths = new ArrayList<>();
            int[] errno = new int[1];
            String name;
            while ((name = NativeFiles.directoryName(handle, errno)) != null) {
                paths.add(dir.resolve(name));
            }
            if (errno[0] == NativeFiles.EILSEQ) {
                throw undecodableName(dir);
            }
            if (errno[0] != 0) {
                throw NativeFiles.nioException(errno[0], dir.toString(), null);
            }
            return paths;
        } finally {
            NativeFiles.closeDirectory(handle);
        }
    }

    /** The directory's entries, in the order the directory returns them. */
    public static Stream<Path> list(Path dir) throws IOException {
        return entries(dir).stream();
    }

    public static DirectoryStream<Path> newDirectoryStream(Path dir) throws IOException {
        return newDirectoryStream(dir, entry -> true);
    }

    public static DirectoryStream<Path> newDirectoryStream(Path dir, String glob) throws IOException {
        Objects.requireNonNull(glob);
        PathMatcher matcher = dir.getFileSystem().getPathMatcher("glob:" + glob);
        return newDirectoryStream(dir, entry -> matcher.matches(entry.getFileName()));
    }

    public static DirectoryStream<Path> newDirectoryStream(Path dir,
            DirectoryStream.Filter<? super Path> filter) throws IOException {
        Objects.requireNonNull(filter);
        return new UnixDirectoryStream(dir, filter);
    }

    /** The file type detectors the class path lists, made at the first probe. */
    private static final class ContentTypeDetectors {
        static final List<FileTypeDetector> LISTED = brolga.internal.ClassPathProviders.fileTypeDetectors();
    }

    /** Asks the listed detectors, then the host's table, then the library's own list. */
    public static String probeContentType(Path path) throws IOException {
        for (FileTypeDetector detector : ContentTypeDetectors.LISTED) {
            String type = detector.probeContentType(path);
            if (type != null) {
                return type;
            }
        }
        Objects.requireNonNull(path, "'file' is null");
        Path name = path.getFileName();
        if (name == null) {
            return null;
        }
        String text = name.toString();
        int dot = text.lastIndexOf('.');
        if (dot < 0 || dot == text.length() - 1) {
            return null;
        }
        String extension = text.substring(dot + 1);
        String type = HostContentTypes.of(extension);
        if (type != null) {
            return type;
        }
        extension = extension.toLowerCase(Locale.ROOT);
        // On macOS the JVM asks the system about a name with one dot only.
        if (text.indexOf('.') == dot) {
            type = CommonContentTypes.ofMacOS(extension);
        }
        return type != null ? type : CommonContentTypes.of(extension);
    }

    /** On macOS the system names the store of a path. On Linux it is the innermost mount of its real path. */
    public static FileStore getFileStore(Path path) throws IOException {
        // Room for two paths of 1,024 bytes, the most the system gives, a type and a flag.
        byte[] store = new byte[2200];
        int length = NativeFiles.store(UnixPath.of(path).systemPath(), store);
        if (length < 0) {
            throw NativeFiles.nioException(-length, path.toString(), null);
        }
        if (length > 0) {
            String[] fields = Pieces.of(new String(store, 0, length, NativeFiles.pathCharset()), '\0');
            long device = StatAttributes.read(path, true).value(NativeFiles.ATTR_DEVICE);
            return new UnixFileStore(fields[0], fields[1], fields[2], fields[3].equals("ro"), device);
        }
        String real = UnixPath.of(path).toRealPath().toString();
        String selectedMount = null;
        String selectedName = null;
        String selectedType = null;
        boolean selectedReadOnly = false;
        try (BufferedReader table = newBufferedReader(Path.of("/proc/self/mountinfo"))) {
            String line;
            while ((line = table.readLine()) != null) {
                int separator = line.indexOf(" - ");
                if (separator < 0) {
                    continue;
                }
                String[] mountFields = Pieces.of(line.substring(0, separator), ' ');
                String[] typeFields = Pieces.of(line.substring(separator + 3), ' ');
                if (mountFields.length < 6 || typeFields.length < 3) {
                    continue;
                }
                String mount = decodeMountField(mountFields[4]);
                if (!(real.equals(mount) || mount.equals("/") || real.startsWith(mount + "/"))) {
                    continue;
                }
                if (selectedMount != null && mount.length() < selectedMount.length()) {
                    continue;
                }
                selectedMount = mount;
                selectedName = decodeMountField(typeFields[1]);
                selectedType = typeFields[0];
                selectedReadOnly = mountFields[5].equals("ro") || mountFields[5].startsWith("ro,")
                        || mountFields[5].endsWith(",ro") || mountFields[5].contains(",ro,");
            }
        }
        if (selectedMount == null) {
            throw new IOException("No file store for " + path);
        }
        long device = StatAttributes.read(path, true).value(NativeFiles.ATTR_DEVICE);
        return new UnixFileStore(selectedMount, selectedName, selectedType, selectedReadOnly, device);
    }

    private static String decodeMountField(String encoded) {
        return encoded.replace("\\040", " ").replace("\\011", "\t")
                .replace("\\012", "\n").replace("\\134", "\\");
    }
}
