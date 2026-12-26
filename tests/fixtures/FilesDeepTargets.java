import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Copies and moves onto targets whose path or name is at or close to Linux's limit, where no longer
 * name fits beside them. Also a copy from a stream while the target's folder is renamed or replaced.
 *
 * <p>It runs in an empty folder that holds {@code other}, a link to a folder on another file system,
 * and removes what it makes.
 */
public class FilesDeepTargets {
    /** The longest path and the longest name that Linux accepts, in bytes. */
    static final int PATH = 4095;

    static final int NAME = 255;

    static final CopyOption REPLACE = StandardCopyOption.REPLACE_EXISTING;
    static final CopyOption ATOMIC = StandardCopyOption.ATOMIC_MOVE;

    static Path here;
    static Path there;

    interface Call {
        Object run() throws IOException;
    }

    public static void main(String[] args) throws IOException {
        here = Path.of("").toAbsolutePath();
        there = Path.of("other").toRealPath();
        Files.writeString(here.resolve("source"), "SOURCE");
        Files.createSymbolicLink(here.resolve("link"), Path.of("source"));
        Files.createDirectory(here.resolve("folder"));

        // A one-byte name in a folder that leaves little or no room for a longer one.
        Path base = here.resolve("deep");
        while (length(base) + 201 < PATH - 300) {
            base = base.resolve("d".repeat(200));
        }
        for (int length = PATH - 20; length <= PATH + 2; length++) {
            Path folder = folderOfLength(base, length - 2);
            Files.createDirectories(folder);
            target("length " + length, folder, folder.resolve("t"));
        }

        // A name as long as a name may be, and one byte longer.
        Path names = Files.createDirectory(here.resolve("names"));
        String[] longest = {
            "a".repeat(NAME),
            "\u00e9".repeat(NAME / 2) + "a",
            "\u20ac".repeat(NAME / 3),
            "\ud834\udd1e".repeat(NAME / 4) + "abc",
        };
        for (String name : longest) {
            String label = "name of " + name.length() + " chars";
            target(label, names, names.resolve(name));
            target(label + " and a byte", names, names.resolve(name + "a"));
        }
        Path both = folderOfLength(base, PATH - NAME - 1);
        Files.createDirectories(both);
        target("longest name at the longest path", both, both.resolve("a".repeat(NAME)));

        for (String change : new String[] {"renamed", "replaced", "linked"}) {
            folderChanges(change);
        }

        delete(here.resolve("deep"));
        delete(names);
        for (String change : new String[] {"renamed", "replaced", "linked"}) {
            delete(here.resolve(change));
            delete(here.resolve(change + "-moved"));
            delete(here.resolve(change + "-other"));
        }
        delete(here.resolve("folder"));
        Files.delete(here.resolve("link"));
        Files.delete(here.resolve("source"));
    }

    static int length(Path path) {
        return path.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    /** A folder under {@code base} whose path has {@code length} bytes. */
    static Path folderOfLength(Path base, int length) {
        Path folder = base;
        while (length - length(folder) - 1 > NAME) {
            folder = folder.resolve("d".repeat(100));
        }
        return folder.resolve("e".repeat(length - length(folder) - 1));
    }

    static void target(String label, Path folder, Path target) throws IOException {
        System.out.println(label);
        Path source = here.resolve("source");
        Path near = here.resolve("near");
        Path far = there.resolve("far");

        seed(target, "OLD");
        InputStream in = new ByteArrayInputStream("new".getBytes());
        report("stream over", folder, target, () -> Files.copy(in, target, REPLACE));
        System.out.println("  left in the stream " + in.available());
        seed(target, "OLD");
        report("copy over", folder, target, () -> Files.copy(source, target, REPLACE).equals(target));
        seed(target, "OLD");
        report("copy over with attributes", folder, target,
                () -> Files.copy(source, target, REPLACE, StandardCopyOption.COPY_ATTRIBUTES).equals(target));
        seed(target, "OLD");
        report("copy of a link over", folder, target,
                () -> Files.copy(here.resolve("link"), target, REPLACE, LinkOption.NOFOLLOW_LINKS).equals(target));
        System.out.println("  a link " + Files.isSymbolicLink(target));
        remove(target);
        seed(target, "OLD");
        report("copy of a folder over", folder, target,
                () -> Files.copy(here.resolve("folder"), target, REPLACE).equals(target));
        report("stream over a folder", folder, target,
                () -> Files.copy(new ByteArrayInputStream("new".getBytes()), target, REPLACE));

        for (CopyOption option : new CopyOption[] {REPLACE, ATOMIC}) {
            seed(target, "OLD");
            Files.writeString(near, "NEAR");
            report("move over " + option, folder, target, () -> Files.move(near, target, option).equals(target));
            Files.deleteIfExists(near);
            seed(target, "OLD");
            Files.writeString(far, "FAR");
            report("move from the other file system " + option, folder, target,
                    () -> Files.move(far, target, option).equals(target));
            Files.deleteIfExists(far);
        }

        // A folder from the other file system over an empty folder.
        remove(target);
        attempt(() -> Files.createDirectory(target));
        Path farFolder = Files.createDirectory(there.resolve("folder"));
        report("folder from the other file system over", folder, target,
                () -> Files.move(farFolder, target, REPLACE).equals(target));
        Files.deleteIfExists(farFolder);

        remove(target);
        report("new from a stream", folder, target,
                () -> Files.copy(new ByteArrayInputStream("new".getBytes()), target));
        remove(target);
        report("new copy", folder, target, () -> Files.copy(source, target).equals(target));
        remove(target);
        Files.writeString(far, "FAR");
        report("new from the other file system", folder, target, () -> Files.move(far, target).equals(target));
        Files.deleteIfExists(far);
        remove(target);
    }

    /** Writes {@code content} at {@code target}, unless the system refuses the path. */
    static void seed(Path target, String content) {
        attempt(() -> {
            Files.deleteIfExists(target);
            return Files.writeString(target, content);
        });
    }

    static void remove(Path target) {
        attempt(() -> Files.deleteIfExists(target));
    }

    static void attempt(Call call) {
        try {
            call.run();
        } catch (IOException refused) {
            // The paths past the limit cannot be made.
        }
    }

    /** What {@code call} returns or throws, what the target then holds and what is beside it. */
    static void report(String what, Path folder, Path target, Call call) throws IOException {
        String result;
        try {
            result = String.valueOf(call.run());
        } catch (FileSystemException e) {
            result = e.getClass().getSimpleName() + " " + e.getReason() + " file " + place(folder, target, e.getFile())
                    + " other " + place(folder, target, e.getOtherFile());
        }
        System.out.println("  " + what + ": " + result + "; " + holds(target) + " " + beside(folder, target));
    }

    static String place(Path folder, Path target, String path) {
        if (path == null) {
            return "none";
        }
        if (path.equals(target.toString())) {
            return "target";
        }
        return path.startsWith(there.toString()) ? "there" : path.startsWith(here.toString()) ? "here" : path;
    }

    static String holds(Path path) {
        try {
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                return "a folder";
            }
            return Files.exists(path, LinkOption.NOFOLLOW_LINKS) ? Files.readString(path) : "nothing";
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The names in {@code folder} other than the target's. */
    static List<String> beside(Path folder, Path target) throws IOException {
        List<String> others = new ArrayList<>();
        try (var all = Files.newDirectoryStream(folder)) {
            for (Path path : all) {
                if (!path.getFileName().equals(target.getFileName())) {
                    others.add(path.getFileName().toString());
                }
            }
        }
        others.sort(null);
        return others;
    }

    /**
     * A copy from a stream over {@code t} in a folder that the first read leaves as it is and the
     * second renames. It then makes another folder, or a link to one, at the old path.
     */
    static void folderChanges(String change) throws IOException {
        Path folder = Files.createDirectory(here.resolve(change));
        Path moved = here.resolve(change + "-moved");
        Path other = here.resolve(change + "-other");
        Files.writeString(folder.resolve("t"), "OLD");
        InputStream in = new InputStream() {
            private int reads;

            @Override
            public int read() {
                throw new AssertionError("read in blocks");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                reads++;
                if (reads == 1) {
                    b[off] = 'n';
                    return 1;
                }
                Files.move(folder, moved);
                if (change.equals("replaced")) {
                    Files.createDirectory(folder);
                    Files.writeString(folder.resolve("t"), "OTHER");
                } else if (change.equals("linked")) {
                    Files.createDirectory(other);
                    Files.writeString(other.resolve("t"), "OTHER");
                    Files.createSymbolicLink(folder, other);
                }
                return -1;
            }
        };
        System.out.println("folder " + change);
        report("stream over", moved, moved.resolve("t"), () -> Files.copy(in, folder.resolve("t"), REPLACE));
        System.out.println("  at the old path " + holds(folder.resolve("t")));
        if (Files.isDirectory(folder)) {
            System.out.println("  beside it " + beside(folder, folder.resolve("t")));
        }
    }

    static void delete(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var all = Files.walk(path)) {
            for (Path one : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(one);
            }
        }
    }
}
