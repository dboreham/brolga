import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a walk says when the tree changes under it: {@code Files.walk}, {@code Files.find} and
 * {@code Files.walkFileTree}, for entries and folders that vanish, are renamed or are replaced
 * before, while and after a folder is opened. A folder named {@code fails-to-read} can be opened
 * and not read, where the harness makes its reads fail.
 */
public class FilesWalkGone {
    private interface Change {
        void apply(Path root) throws IOException;
    }

    private interface Setup {
        /** Builds the tree under {@code root} and returns the change to make during the walk. */
        Change build(Path root) throws IOException;
    }

    private enum Walker {
        WALK,
        FIND,
        TREE
    }

    private static final FileVisitOption[] NOFOLLOW = {};
    private static final FileVisitOption[] FOLLOW = {FileVisitOption.FOLLOW_LINKS};
    private static final Walker[] TREE_ONLY = {Walker.TREE};

    public static void main(String[] args) throws IOException {
        report("a file vanishes", "0", root -> {
            List<Path> files = three(root);
            return r -> Files.delete(files.get(1));
        });
        report("a folder vanishes before it is opened", "0", root -> {
            List<Path> folders = threeFolders(root);
            return r -> remove(folders.get(1));
        });
        // Here the folder changes before its entries are read, and the DirectoryStream documentation
        // leaves open whether they show it. A JVM on macOS shows the folder from before.
        boolean showsLaterChanges = System.getenv("SHOWS_LATER_CHANGES") != null;
        if (showsLaterChanges) {
            report("a folder that was just returned is emptied", "d", root -> {
                Path d = folderAndFile(root);
                return r -> {
                    Files.delete(d.resolve("x"));
                    Files.delete(d.resolve("y"));
                };
            });
            report("a folder that was just returned is removed", "d", root -> {
                Path d = folderAndFile(root);
                return r -> remove(d);
            });
            report("a folder that was just returned gains a file", "d", root -> {
                Path d = folderAndFile(root);
                return r -> Files.createFile(d.resolve("w"));
            });
            // walk and find list nothing here, where the JVM, which holds the folder open, reports
            // each entry of it.
            report("a folder that was just returned is renamed", "d", TREE_ONLY, root -> {
                Path d = folderAndFile(root);
                return r -> Files.move(d, r.resolve("e"));
            });
            report("a folder that was just returned is replaced", "d", TREE_ONLY, root -> {
                Path d = folderAndFile(root);
                return r -> {
                    Files.move(d, r.resolve("e"));
                    Files.createDirectory(d);
                    Files.createFile(d.resolve("new"));
                };
            });
            report("a file takes the place of a folder that was just returned", "d", root -> {
                Path d = folderAndFile(root);
                return r -> {
                    remove(d);
                    Files.createFile(d);
                };
            });
            report("a link takes the place of a folder that was just returned", "d", root -> {
                Path d = folderAndFile(root);
                Path other = root.resolveSibling(root.getFileName() + ".target");
                Files.createDirectory(other);
                Files.createFile(other.resolve("elsewhere"));
                return r -> {
                    remove(d);
                    Files.createSymbolicLink(d, other);
                };
            });
        }
        report("an entry of an opened folder vanishes", "first", root -> {
            List<Path> files = threeIn(root);
            return r -> Files.delete(files.get(1));
        });
        report("an opened folder vanishes after its first entry", "first", root -> {
            threeIn(root);
            return r -> remove(r.resolve("d"));
        });
        report("an opened folder is renamed after its first entry", "first", root -> {
            threeIn(root);
            return r -> Files.move(r.resolve("d"), r.resolve("e"));
        });
        report("a file takes the place of an opened folder", "first", root -> {
            threeIn(root);
            return r -> {
                remove(r.resolve("d"));
                Files.createFile(r.resolve("d"));
            };
        });
        // A folder behind a link and the start itself are opened before they change, as above.
        for (String kind : showsLaterChanges
                ? new String[] {"file", "folder"} : new String[] {"file"}) {
            report("the target of a link to a " + kind + " vanishes", "0", root -> {
                Path target = root.resolveSibling(root.getFileName() + ".target");
                if (kind.equals("file")) {
                    Files.createFile(target);
                } else {
                    Files.createDirectory(target);
                    Files.createFile(target.resolve("in"));
                }
                Files.createSymbolicLink(root.resolve("0"), target);
                Files.createSymbolicLink(root.resolve("1"), target);
                return r -> remove(target);
            });
        }
        report("a link vanishes", "0", root -> {
            Files.createSymbolicLink(root.resolve("0"), Path.of("nowhere"));
            Files.createSymbolicLink(root.resolve("1"), Path.of("nowhere"));
            List<Path> links = listed(root);
            return r -> Files.delete(links.get(1));
        });
        if (showsLaterChanges) {
            report("the start vanishes", "", root -> {
                Files.createFile(root.resolve("a"));
                return r -> remove(r);
            });
        }

        report("a folder cannot be read once it is open", "", root -> {
            Files.createFile(Files.createDirectory(root.resolve("fails-to-read")).resolve("x"));
            Files.createFile(root.resolve("z"));
            return r -> { };
        });

        maxDepth();
        theIssue();
        stream();
        descriptors();
    }

    /**
     * Walks a new tree with each walker, with links followed and not, and makes the change once:
     * at the start when {@code when} is empty, at the first entry listed under {@code d} when it is
     * "first", and otherwise at the entry of that name, "0" being the first that the root lists.
     */
    private static void report(String label, String when, Setup setup) throws IOException {
        report(label, when, Walker.values(), setup);
    }

    private static void report(String label, String when, Walker[] walkers, Setup setup)
            throws IOException {
        System.out.println(label);
        for (Walker walker : walkers) {
            for (FileVisitOption[] options : new FileVisitOption[][] {NOFOLLOW, FOLLOW}) {
                Path root = Files.createTempDirectory("walk-gone");
                Change change = setup.build(root);
                Path at = when.isEmpty() ? root
                        : when.equals("0") ? listed(root).get(0)
                        : when.equals("first") ? listed(root.resolve("d")).get(0)
                        : root.resolve(when);
                System.out.print("  " + walker + (options.length == 0 ? "" : " following") + ":");
                if (walker == Walker.TREE) {
                    tree(root, at, change, options);
                } else {
                    iterate(root, at, change, walker, options);
                }
                System.out.println();
                if (Files.exists(root.resolve("fails-to-read"))) {
                    Files.move(root.resolve("fails-to-read"), root.resolve("read-again"));
                }
                remove(root);
                remove(root.resolveSibling(root.getFileName() + ".target"));
            }
        }
    }

    /** Goes on after each failure, and says whether there is more once the walk has ended. */
    private static void iterate(Path root, Path at, Change change, Walker walker, FileVisitOption[] options)
            throws IOException {
        try (Stream<Path> paths = walker == Walker.WALK
                ? Files.walk(root, options)
                : Files.find(root, Integer.MAX_VALUE, (path, attributes) -> true, options)) {
            Iterator<Path> it = paths.iterator();
            boolean changed = false;
            int failures = 0;
            while (failures < 10) {
                try {
                    if (!it.hasNext()) {
                        break;
                    }
                    Path path = it.next();
                    System.out.print(" " + name(root, path));
                    if (!changed && path.equals(at)) {
                        changed = true;
                        change.apply(root);
                    }
                } catch (UncheckedIOException e) {
                    failures++;
                    System.out.print(" [" + describe(root, e.getCause()) + "]");
                }
            }
            System.out.print(" | more " + it.hasNext());
        } catch (IOException e) {
            System.out.print(" threw " + describe(root, e));
        }
    }

    private static void tree(Path root, Path at, Change change, FileVisitOption[] options) throws IOException {
        Files.walkFileTree(root, Set.of(options), Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {
            private boolean changed;

            private void changeAt(Path path) throws IOException {
                if (!changed && path.equals(at)) {
                    changed = true;
                    change.apply(root);
                }
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes)
                    throws IOException {
                System.out.print(" pre " + name(root, dir));
                changeAt(dir);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                System.out.print(" file " + name(root, file) + (attributes.isSymbolicLink() ? "@" : ""));
                changeAt(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException failure) {
                System.out.print(" failed " + describe(root, failure));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException failure) {
                System.out.print(" post " + name(root, dir)
                        + (failure == null ? "" : " " + describe(root, failure)));
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** An entry at the greatest depth is read although it is not listed. */
    private static void maxDepth() throws IOException {
        Path root = Files.createTempDirectory("walk-gone");
        Files.createDirectory(root.resolve("a"));
        Files.createDirectory(root.resolve("b"));
        List<Path> folders = listed(root);
        System.out.print("at the greatest depth:");
        try (Stream<Path> paths = Files.walk(root, 1)) {
            Iterator<Path> it = paths.iterator();
            it.next();
            it.next();
            Files.delete(folders.get(1));
            try {
                System.out.print(" more " + it.hasNext());
            } catch (UncheckedIOException e) {
                System.out.print(" [" + describe(root, e.getCause()) + "]");
            }
            System.out.println(" then more " + it.hasNext());
        }
        remove(root);
    }

    private static void theIssue() throws IOException {
        Path folder = Files.createTempDirectory("walk-gone");
        Path a = Files.createFile(folder.resolve("a"));
        Path b = Files.createFile(folder.resolve("b"));
        try (var walk = Files.walk(folder)) {
            Iterator<Path> it = walk.iterator();
            it.next();
            Files.delete(it.next().equals(a) ? b : a);
            System.out.println("more: " + it.hasNext());
        } catch (UncheckedIOException e) {
            System.out.println("cause: " + e.getCause().getClass().getSimpleName());
        }
        remove(folder);
    }

    /** A stream operation ends with the failure. */
    private static void stream() throws IOException {
        Path root = Files.createTempDirectory("walk-gone");
        List<Path> files = three(root);
        try (Stream<Path> paths = Files.walk(root)) {
            paths.forEach(path -> {
                System.out.print(name(root, path) + " ");
                if (path.equals(files.get(0))) {
                    try {
                        Files.delete(files.get(1));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            });
            System.out.println("ended");
        } catch (UncheckedIOException e) {
            System.out.println("threw " + describe(root, e.getCause()));
        }
        remove(root);
    }

    /** A walk that ends early, in any way, keeps no folder open. */
    private static void descriptors() throws IOException {
        Path root = Files.createTempDirectory("walk-gone");
        Path d = Files.createDirectory(root.resolve("d"));
        Files.createFile(d.resolve("x"));
        long before = open();
        for (int i = 0; i < 200; i++) {
            try (Stream<Path> paths = Files.walk(root)) {
                paths.findFirst();
            }
            try (Stream<Path> paths = Files.walk(root)) {
                Iterator<Path> it = paths.iterator();
                it.next();
                it.next();
            }
            try (Stream<Path> paths = Files.walk(root)) {
                paths.forEach(path -> { });
            }
            for (FileVisitResult result : FileVisitResult.values()) {
                Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                        return result;
                    }
                });
            }
            try {
                Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                        throw new IllegalStateException("stop");
                    }
                });
            } catch (IllegalStateException e) {
                if (i == 0) {
                    System.out.println("thrown from preVisitDirectory: " + e.getMessage());
                }
            }
        }
        System.out.println("folders left open: " + (open() - before >= 100));
        remove(root);
    }

    private static long open() throws IOException {
        try (Stream<Path> descriptors = Files.list(Path.of("/proc/self/fd"))) {
            return descriptors.count();
        }
    }

    private static String name(Path root, Path path) {
        String name = root.relativize(path).toString();
        return name.isEmpty() ? "." : name;
    }

    private static String describe(Path root, IOException failure) {
        String file = failure instanceof FileSystemException at ? " " + name(root, Path.of(at.getFile())) : "";
        return failure.getClass().getSimpleName() + file;
    }

    private static List<Path> listed(Path folder) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            for (Path entry : stream) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /** Three files in the root, in the order it lists them. */
    private static List<Path> three(Path root) throws IOException {
        for (String name : new String[] {"a", "b", "c"}) {
            Files.createFile(root.resolve(name));
        }
        return listed(root);
    }

    private static List<Path> threeFolders(Path root) throws IOException {
        for (String name : new String[] {"a", "b", "c"}) {
            Files.createFile(Files.createDirectory(root.resolve(name)).resolve("in"));
        }
        return listed(root);
    }

    /** A folder {@code d} of three files, returned in the order it lists them. */
    private static List<Path> threeIn(Path root) throws IOException {
        Path d = Files.createDirectory(root.resolve("d"));
        for (String name : new String[] {"w", "x", "y"}) {
            Files.createFile(d.resolve(name));
        }
        return listed(d);
    }

    /** A folder {@code d} of two files beside one file. */
    private static Path folderAndFile(Path root) throws IOException {
        Path d = Files.createDirectory(root.resolve("d"));
        Files.createFile(d.resolve("x"));
        Files.createFile(d.resolve("y"));
        Files.createFile(root.resolve("z"));
        return d;
    }

    private static void remove(Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            for (Path entry : listed(path)) {
                remove(entry);
            }
        }
        Files.deleteIfExists(path);
    }
}
