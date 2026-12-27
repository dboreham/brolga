import java.io.IOException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * In which order {@code Files.move} and {@code Files.copy} look at their options, the source and
 * the target: each case has two faults or more, and the exception tells which one was seen first.
 * It works in the folder for temporary files and in {@code /dev/shm}, which is another file system.
 */
public class FileMoveChecks {
    static final String[] SOURCES = {"missing", "file", "unreadable", "folder", "full", "locked-folder", "locked-full"};
    static final String[] TARGETS = {"none", "file", "folder", "full", "dangling", "no-parent", "same", "locked-parent"};
    static final CopyOption[][] OPTIONS = {{}, {StandardCopyOption.REPLACE_EXISTING}, {StandardCopyOption.ATOMIC_MOVE}};
    static int cases;

    static void mode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    static Path source(Path top, String kind) throws IOException {
        Path source = top.resolve("source");
        switch (kind) {
            case "missing" -> { }
            case "file" -> Files.writeString(source, "text");
            case "unreadable" -> mode(Files.writeString(source, "text"), "---------");
            default -> {
                Files.createDirectory(source);
                if (kind.endsWith("full")) {
                    Files.writeString(source.resolve("inside"), "x");
                }
                if (kind.startsWith("locked")) {
                    mode(source, "r-xr-xr-x");
                }
            }
        }
        return source;
    }

    static Path target(Path top, String kind, Path source) throws IOException {
        Path target = top.resolve("target");
        switch (kind) {
            case "none" -> { }
            case "file" -> Files.writeString(target, "old");
            case "folder" -> Files.createDirectory(target);
            case "full" -> Files.writeString(Files.createDirectory(target).resolve("inside"), "y");
            case "dangling" -> Files.createSymbolicLink(target, Path.of("nowhere"));
            case "no-parent" -> target = top.resolve("absent/target");
            case "same" -> target = source;
            default -> {
                Path parent = Files.createDirectory(top.resolve("parent"));
                mode(parent, "r-xr-xr-x");
                target = parent.resolve("target");
            }
        }
        return target;
    }

    interface Action {
        Object run() throws Exception;
    }

    static String outcome(Path here, Path there, Action action) {
        String text;
        try {
            action.run();
            return "done";
        } catch (NullPointerException e) {
            // The JVM describes the null expression in the message. That text is not compared.
            return e.getClass().getName();
        } catch (Exception e) {
            text = e.toString();
        }
        return text.replace(there.toString(), "$THERE").replace(here.toString(), "$HERE");
    }

    static void run(Path first, Path second, boolean move, String from, String to, CopyOption[] options) throws Exception {
        Path here = Files.createDirectory(first.resolve("a" + cases));
        Path there = Files.createDirectory(second.resolve("b" + cases++));
        Path source = source(here, from);
        Path target = target(there, to, source);
        String result = outcome(here, there, () -> move ? Files.move(source, target, options) : Files.copy(source, target, options));
        System.out.println("  " + from + " to " + to + " " + Arrays.toString(options) + ": " + result);
    }

    static void remove(Path top) throws IOException {
        List<Path> folders;
        try (var walk = Files.walk(top)) {
            folders = walk.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)).toList();
        }
        for (Path folder : folders) {
            mode(folder, "rwx------");
        }
        try (var walk = Files.walk(top)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path one = Files.createTempDirectory("moves");
        Path other = Files.createTempDirectory(Path.of("/dev/shm"), "moves");
        try {
            check(one, other);
        } finally {
            remove(one);
            remove(other);
        }
    }

    static void check(Path one, Path other) throws Exception {
        for (Path second : new Path[] {one, other}) {
            for (boolean move : new boolean[] {true, false}) {
                System.out.println((move ? "move" : "copy") + (second == one ? ", same file system" : ", another file system"));
                for (CopyOption[] options : OPTIONS) {
                    if (!move && options.length == 1 && options[0] == StandardCopyOption.ATOMIC_MOVE) {
                        continue;
                    }
                    for (String from : SOURCES) {
                        for (String to : TARGETS) {
                            run(one, second, move, from, to, options);
                        }
                    }
                }
            }
        }
        System.out.println("options");
        CopyOption[][] odd = {{null}, {StandardCopyOption.REPLACE_EXISTING, null}, {null, LinkOption.NOFOLLOW_LINKS},
            {StandardCopyOption.COPY_ATTRIBUTES}, {StandardCopyOption.COPY_ATTRIBUTES, null}, {null, StandardCopyOption.COPY_ATTRIBUTES},
            {StandardCopyOption.ATOMIC_MOVE}, {StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING}, {StandardCopyOption.ATOMIC_MOVE, null},
            {LinkOption.NOFOLLOW_LINKS}};
        for (CopyOption[] options : odd) {
            for (boolean move : new boolean[] {true, false}) {
                System.out.print(move ? "move" : "copy");
                run(one, one, move, "missing", "file", options);
            }
        }
        System.out.println("  null target, missing source: " + outcome(one, other, () -> Files.move(one.resolve("missing"), null)));
        System.out.println("  null options, missing source: " + outcome(one, other, () -> Files.move(one.resolve("missing"), one, (CopyOption[]) null)));
    }
}
