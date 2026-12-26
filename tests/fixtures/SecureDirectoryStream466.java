import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

public class SecureDirectoryStream466 {
    interface OwnView extends PosixFileAttributeView {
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
                    targets.put(fd.getFileName().toString(), "closed probe descriptor");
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

    static void result(String label, Action action) {
        try {
            action.run();
            System.out.println(label + "=ok");
        } catch (Exception e) {
            System.out.println(label + "=" + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    interface Action {
        void run() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sds466-");
        Path live = Files.createDirectory(root.resolve("live"));
        Path moved = root.resolve("moved");
        Path outside = Files.createDirectory(root.resolve("outside"));
        Files.writeString(live.resolve("file"), "inside");
        Files.writeString(outside.resolve("file"), "outside");
        Files.createDirectory(live.resolve("child"));
        Files.createDirectory(outside.resolve("child"));
        Files.writeString(live.resolve("child/item"), "inside");
        Files.writeString(outside.resolve("child/item"), "outside");
        long before = descriptors(root);
        Map<String, String> rawBefore = rawDescriptors();
        try (DirectoryStream<Path> plain = Files.newDirectoryStream(live)) {
            System.out.println("secure=" + (plain instanceof SecureDirectoryStream<?>));
            @SuppressWarnings("unchecked")
            SecureDirectoryStream<Path> stream = (SecureDirectoryStream<Path>) plain;
            Files.move(live, moved);
            Files.createSymbolicLink(live, outside);
            stream.deleteFile(Path.of("file"));
            System.out.println("delete-in=" + !Files.exists(moved.resolve("file")));
            System.out.println("delete-out=" + Files.readString(outside.resolve("file")));
            Files.writeString(moved.resolve("file"), "inside");
            BasicFileAttributeView view = stream.getFileAttributeView(Path.of("file"), BasicFileAttributeView.class);
            System.out.println("view-size=" + view.readAttributes().size());
            System.out.println("basic-not-posix=" + !(view instanceof PosixFileAttributeView));
            System.out.println("basic-attrs-not-posix=" + !(view.readAttributes() instanceof PosixFileAttributes));
            System.out.println("owner-is-posix=" + (stream.getFileAttributeView(Path.of("file"),
                    FileOwnerAttributeView.class) instanceof PosixFileAttributeView));
            BasicFileAttributeView self = stream.getFileAttributeView(BasicFileAttributeView.class);
            System.out.println("self-dir=" + self.readAttributes().isDirectory());
            System.out.println("unknown=" + (stream.getFileAttributeView(FileAttributeView.class) == null));
            System.out.println("own-type=" + stream.getFileAttributeView(Path.of("file"), OwnView.class));
            result("null-type", () -> stream.getFileAttributeView((Class<FileAttributeView>) null));
            SecureDirectoryStream<Path> child = stream.newDirectoryStream(Path.of("child"));
            Files.move(moved.resolve("child"), moved.resolve("child-old"));
            Files.createSymbolicLink(moved.resolve("child"), outside.resolve("child"));
            child.deleteFile(Path.of("item"));
            System.out.println("child-in=" + !Files.exists(moved.resolve("child-old/item")));
            System.out.println("child-out=" + Files.readString(outside.resolve("child/item")));
            stream.close();
            result("closed-delete", () -> stream.deleteFile(Path.of("file")));
            result("closed-view", view::readAttributes);
            result("closed-self", self::readAttributes);
            System.out.println("closed-kind=" + stream.getFileAttributeView(FileOwnerAttributeView.class).name());
            System.out.println("child-still-open=" + child.getFileAttributeView(BasicFileAttributeView.class)
                    .readAttributes().isDirectory());
            child.close();
            result("child-closed", () -> child.deleteFile(Path.of("item")));
        }
        long after = descriptors(root);
        checkRaw(rawBefore, rawDescriptors());
        System.out.println("descriptors=" + (after == before));
        Files.delete(live);
        Files.delete(moved.resolve("child"));
        Files.delete(moved.resolve("child-old"));
        Files.delete(moved.resolve("file"));
        Files.delete(moved);
        Files.delete(outside.resolve("child/item"));
        Files.delete(outside.resolve("child"));
        Files.delete(outside.resolve("file"));
        Files.delete(outside);
        Files.delete(root);
    }
}
