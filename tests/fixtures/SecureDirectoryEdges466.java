import java.nio.file.*;
import java.nio.file.attribute.*;
import java.net.URI;
import java.util.*;

public class SecureDirectoryEdges466 {
    static class OtherPath implements Path {
        final Path path;
        OtherPath(Path path) { this.path = path; }
        public FileSystem getFileSystem() { return path.getFileSystem(); }
        public boolean isAbsolute() { return path.isAbsolute(); }
        public Path getRoot() { return path.getRoot(); }
        public Path getFileName() { return path.getFileName(); }
        public Path getParent() { return path.getParent(); }
        public int getNameCount() { return path.getNameCount(); }
        public Path getName(int index) { return path.getName(index); }
        public Path subpath(int begin, int end) { return path.subpath(begin, end); }
        public boolean startsWith(Path other) { return path.startsWith(other); }
        public boolean endsWith(Path other) { return path.endsWith(other); }
        public Path normalize() { return path.normalize(); }
        public Path resolve(Path other) { return path.resolve(other); }
        public Path relativize(Path other) { return path.relativize(other); }
        public URI toUri() { return null; }
        public Path toAbsolutePath() { return path.toAbsolutePath(); }
        public Path toRealPath(LinkOption... options) throws java.io.IOException { return path.toRealPath(options); }
        public WatchKey register(WatchService watcher, WatchEvent.Kind<?>[] events,
                WatchEvent.Modifier... modifiers) { return null; }
        public int compareTo(Path other) { return 0; }
        public String toString() { return path.toString(); }
    }

    // Set where there is no /proc/self/fd to list. Every count is then empty.
    static final boolean UNLISTED = System.getenv("NO_DESCRIPTOR_LIST") != null;

    static long descriptors(Path root) throws Exception {
        if (UNLISTED) {
            return 0;
        }
        String prefix = root.toString() + "/";
        long count = 0;
        try (var entries = Files.list(Path.of("/proc/self/fd"))) {
            for (Path fd : entries.toList()) {
                try {
                    String target = Files.readSymbolicLink(fd).toString();
                    if (target.equals(root.toString()) || target.startsWith(prefix)) {
                        count++;
                    }
                } catch (NoSuchFileException ignored) {
                    // The descriptor used to list /proc/self/fd can close before this read.
                }
            }
        }
        return count;
    }

    static Map<String, String> rawDescriptors() throws Exception {
        Map<String, String> targets = new TreeMap<>();
        if (UNLISTED) {
            return targets;
        }
        try (var entries = Files.list(Path.of("/proc/self/fd"))) {
            for (Path fd : entries.toList()) {
                try {
                    targets.put(fd.getFileName().toString(), Files.readSymbolicLink(fd).toString());
                } catch (NoSuchFileException ignored) {
                    // It closed since the listing, so nothing holds it.
                }
            }
        }
        return targets;
    }

    static void checkRaw(Map<String, String> before, Map<String, String> after) {
        if (before.size() != after.size()) {
            System.err.println("descriptor totals changed: before=" + before.size() + " " + before
                    + ", after=" + after.size() + " " + after);
        }
    }


    interface Act { void run() throws Exception; }
    static void run(String label, Act action) {
        try { action.run(); System.out.println(label + "=ok"); }
        catch (Exception e) { System.out.println(label + "=" + e.getClass().getSimpleName() + ":" + e.getMessage()); }
    }
    static void runType(String label, Act action) {
        try { action.run(); System.out.println(label + "=ok"); }
        catch (Exception e) { System.out.println(label + "=" + e.getClass().getSimpleName()); }
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sds-edges-");
        Path dir = Files.createDirectory(root.resolve("dir"));
        Path sub = Files.createDirectory(dir.resolve("sub"));
        Files.createDirectory(sub.resolve("empty"));
        Files.writeString(sub.resolve("file"), "x");
        Files.createSymbolicLink(dir.resolve("link"), sub);
        try (var stream = (SecureDirectoryStream<Path>) Files.newDirectoryStream(dir)) {
            for (String text : new String[]{"", ".", "..", "sub/file"}) {
                Path path = Path.of(text);
                run("open[" + text + "]", () -> { try (var child = stream.newDirectoryStream(path)) {} });
                run("attr[" + text + "]", () -> stream.getFileAttributeView(path, BasicFileAttributeView.class).readAttributes());
            }
            long beforeFailedOpen = descriptors(root);
            Map<String, String> rawBeforeFailedOpen = rawDescriptors();
            run("nofollow-open", () -> stream.newDirectoryStream(Path.of("link"), LinkOption.NOFOLLOW_LINKS));
            long afterFailedOpen = descriptors(root);
            checkRaw(rawBeforeFailedOpen, rawDescriptors());
            System.out.println("failed-open-descriptors=" + (afterFailedOpen == beforeFailedOpen));
            run("nofollow-read", () -> System.out.println("is-link=" + stream.getFileAttributeView(
                    Path.of("link"), BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                    .readAttributes().isSymbolicLink()));
            run("nofollow-set", () -> stream.getFileAttributeView(Path.of("link"), BasicFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS).setTimes(FileTime.fromMillis(0), null, null));
            run("nofollow-no-times", () -> stream.getFileAttributeView(Path.of("link"), BasicFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS).setTimes(null, null, null));
            run("delete-file-dir", () -> stream.deleteFile(Path.of("sub")));
            run("delete-dir-file", () -> stream.deleteDirectory(Path.of("sub/file")));
            run("delete-empty", () -> stream.deleteFile(Path.of("")));
            run("delete-dir-empty", () -> stream.deleteDirectory(Path.of("")));
            run("delete-dot", () -> stream.deleteFile(Path.of(".")));
            run("delete-dotdot", () -> stream.deleteFile(Path.of("..")));
            run("delete-dir-dot", () -> stream.deleteDirectory(Path.of(".")));
            run("delete-dir-dotdot", () -> stream.deleteDirectory(Path.of("..")));
            run("delete-link", () -> stream.deleteFile(Path.of("link")));
            System.out.println("link-target=" + Files.exists(sub));
            run("delete-nested-file", () -> stream.deleteFile(Path.of("sub/file")));
            run("delete-nested-dir", () -> stream.deleteDirectory(Path.of("sub/empty")));
            run("move-empty", () -> stream.move(Path.of(""), stream, Path.of("x")));
            run("move-dot", () -> stream.move(Path.of("."), stream, Path.of(".")));
            run("move-dotdot", () -> stream.move(Path.of(".."), stream, Path.of("..")));
            Files.writeString(sub.resolve("file"), "x");
            run("move-nested", () -> stream.move(Path.of("sub/file"), stream, Path.of("sub/moved")));
            System.out.println("moved=" + Files.exists(sub.resolve("moved")));
            Files.createDirectory(sub.resolve("otherdir"));
            run("move-file-over-dir", () -> stream.move(Path.of("sub/moved"), stream, Path.of("sub/otherdir")));
            Files.createDirectory(sub.resolve("empty2"));
            Files.createDirectory(sub.resolve("full"));
            Files.writeString(sub.resolve("full/item"), "x");
            run("open-nested", () -> { try (var child = stream.newDirectoryStream(Path.of("sub/full"))) {} });
            run("move-dir-over-full", () -> stream.move(Path.of("sub/empty2"), stream, Path.of("sub/full")));
            run("move-dir-into-self", () -> stream.move(Path.of("sub/full"), stream, Path.of("sub/full/x")));
            runType("options-null", () -> stream.newDirectoryStream(Path.of("sub"), (LinkOption[]) null));
            runType("delete-null", () -> stream.deleteFile(null));
            runType("move-target-null", () -> stream.move(Path.of("sub/moved"), null, Path.of("x")));
            runType("foreign-child", () -> { try (var child = stream.newDirectoryStream(
                    new OtherPath(Path.of("sub/full")))) {} });
            runType("foreign-view", () -> stream.getFileAttributeView(
                    new OtherPath(Path.of("sub/moved")), BasicFileAttributeView.class));
            runType("foreign-move-source", () -> stream.move(
                    new OtherPath(Path.of("sub/moved")), stream, Path.of("x")));
            runType("foreign-move-target", () -> stream.move(
                    Path.of("sub/moved"), stream, new OtherPath(Path.of("x"))));
            runType("foreign-delete", () -> stream.deleteFile(new OtherPath(Path.of("sub/moved"))));
            Files.writeString(dir.resolve("absolute"), "x");
            run("delete-absolute", () -> stream.deleteFile(dir.resolve("absolute").toAbsolutePath()));
            System.out.println("absolute-gone=" + !Files.exists(dir.resolve("absolute")));
            Path shut = dir.resolve("shut");
            Files.writeString(shut, "s");
            Files.setPosixFilePermissions(shut, Set.of());
            var posix = stream.getFileAttributeView(Path.of("shut"), PosixFileAttributeView.class);
            var nofollow = stream.getFileAttributeView(Path.of("shut"), PosixFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS);
            long beforeFailedOperation = descriptors(root);
            Map<String, String> rawBeforeFailedOperation = rawDescriptors();
            run("perms-unreadable", () -> posix.setPermissions(Set.of(PosixFilePermission.OWNER_WRITE)));
            run("perms-unreadable-nofollow", () -> nofollow.setPermissions(Set.of(PosixFilePermission.OWNER_WRITE)));
            run("times-unreadable", () -> posix.setTimes(FileTime.fromMillis(5000), null, null));
            run("child-unreadable-file", () -> stream.newDirectoryStream(Path.of("shut")));
            run("child-unreadable-file-nofollow", () -> stream.newDirectoryStream(
                    Path.of("shut"), LinkOption.NOFOLLOW_LINKS));
            run("plain-unreadable-file", () -> {
                try {
                    Files.newDirectoryStream(shut);
                } catch (FileSystemException e) {
                    System.out.println("plain " + e.getClass().getSimpleName());
                }
            });
            run("no-times-unreadable", () -> posix.setTimes(null, null, FileTime.fromMillis(5000)));
            run("owner-unreadable", () -> posix.setOwner(posix.getOwner()));
            var here = stream.getFileAttributeView(Path.of(""), PosixFileAttributeView.class);
            run("perms-empty", () -> here.setPermissions(PosixFilePermissions.fromString("rwx--x---")));
            System.out.println("perms-empty=" + PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)));
            run("perms-empty-nofollow", () -> stream.getFileAttributeView(Path.of(""), PosixFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS).setPermissions(PosixFilePermissions.fromString("rwxr-x---")));
            long afterFailedOperation = descriptors(root);
            checkRaw(rawBeforeFailedOperation, rawDescriptors());
            System.out.println("failed-operation-descriptors=" + (afterFailedOperation == beforeFailedOperation));
            System.out.println("basic-not-posix=" + !(stream.getFileAttributeView(
                    Path.of("shut"), BasicFileAttributeView.class) instanceof PosixFileAttributeView));
            System.out.println("owner-is-posix=" + (stream.getFileAttributeView(
                    Path.of("shut"), FileOwnerAttributeView.class) instanceof PosixFileAttributeView));
            runType("no-times-missing", () -> stream.getFileAttributeView(
                    Path.of("gone"), BasicFileAttributeView.class).setTimes(null, null, null));
            GroupPrincipal group = posix.readAttributes().group();
            run("group-as-owner", () -> posix.setOwner(group));
            stream.close();
            run("closed-group-as-owner", () -> posix.setOwner(group));
            runType("closed-null-delete", () -> stream.deleteFile(null));
            runType("closed-null-child", () -> stream.newDirectoryStream(null));
            runType("closed-null-option", () -> stream.newDirectoryStream(
                    Path.of("sub"), (LinkOption) null));
            runType("closed-null-move", () -> stream.move(null, null, null));
            runType("closed-null-owner", () -> posix.setOwner(null));
            runType("closed-null-group", () -> posix.setGroup(null));
            runType("closed-no-times", () -> posix.setTimes(null, null, null));
        }
        Files.delete(dir.resolve("shut"));
        Files.delete(sub.resolve("full/item"));
        Files.delete(sub.resolve("full"));
        Files.delete(sub.resolve("empty2"));
        Files.delete(sub.resolve("otherdir"));
        Files.delete(sub.resolve("moved"));
        Files.delete(sub);
        Files.delete(dir);
        Files.delete(root);
    }
}
