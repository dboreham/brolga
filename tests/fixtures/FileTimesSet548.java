import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Instant;
import java.util.Set;

/** Times a program sets, the creation time and times before 1970 among them. */
public class FileTimesSet548 {
    interface Step {
        Object run() throws Exception;
    }

    static Path folder;
    static int count;

    static void step(String name, Step step) {
        String said;
        try {
            said = String.valueOf(step.run());
        } catch (Exception e) {
            said = e.getClass().getSimpleName() + (e instanceof IOException ? " " + e.getMessage() : "");
        }
        System.out.println(name + ": " + said.replace(folder.toString(), "FOLDER"));
    }

    static Path file() throws IOException {
        return Files.createFile(folder.resolve("f" + count++));
    }

    static Path linkTo(Path target) throws IOException {
        return Files.createSymbolicLink(folder.resolve("l" + count++), target);
    }

    static FileTime at(String time) {
        return FileTime.from(Instant.parse(time));
    }

    static BasicFileAttributeView view(Path path, LinkOption... options) {
        return Files.getFileAttributeView(path, BasicFileAttributeView.class, options);
    }

    /** The creation and modification time of the file itself. */
    static String times(Path path) throws IOException {
        BasicFileAttributes a = view(path, LinkOption.NOFOLLOW_LINKS).readAttributes();
        return "created " + shown(a.creationTime()) + ", modified " + shown(a.lastModifiedTime()) + ", accessed "
                + shown(a.lastAccessTime());
    }

    private static String shown(FileTime time) {
        return Math.abs(System.currentTimeMillis() - time.toMillis()) < 600_000 ? "now" : time.toString();
    }

    public static void main(String[] args) throws Exception {
        folder = Files.createTempDirectory("times");
        for (String time : new String[] {"2001-02-03T04:05:06.789123456Z", "2040-01-01T00:00:00.5Z",
                "1970-01-01T00:00:00Z", "1969-12-31T23:59:59.5Z", "1960-01-01T00:00:00Z", "1960-01-01T00:00:00.25Z",
                "1900-01-01T00:00:00.000000001Z", "2300-01-01T00:00:00Z"}) {
            for (String name : new String[] {"creationTime", "lastModifiedTime", "lastAccessTime"}) {
                step(name + " " + time, () -> {
                    Path file = file();
                    Files.setAttribute(file, name, at(time));
                    return times(file);
                });
            }
        }

        // Too early to count in nanoseconds. The JVM reads the time that is then set in microseconds.
        for (String time : new String[] {"1601-01-01T00:00:00Z", "0001-01-01T00:00:00Z"}) {
            step("creationTime " + time, () -> {
                Path file = file();
                Files.setAttribute(file, "creationTime", at(time));
                return times(file);
            });
        }

        FileTime some = at("2001-02-03T04:05:06.75Z");
        FileTime older = at("1999-01-01T00:00:00.5Z");
        FileTime[][] each = {{some, some, older}, {older, null, some}, {null, some, older}, {null, null, some},
                {null, null, null}};
        for (int i = 0; i < each.length; i++) {
            FileTime[] set = each[i];
            step("set " + i, () -> {
                Path file = file();
                view(file).setTimes(set[0], set[1], set[2]);
                return times(file);
            });
            step("set " + i + " through a link", () -> {
                Path file = file();
                view(linkTo(file)).setTimes(set[0], set[1], set[2]);
                return times(file);
            });
            step("set " + i + " of a link", () -> {
                Path file = file();
                Path link = linkTo(file);
                view(link, LinkOption.NOFOLLOW_LINKS).setTimes(set[0], set[1], set[2]);
                return times(link) + ", its target " + times(file);
            });
        }
        step("older, then created", () -> {
            Path file = file();
            view(file).setTimes(older, null, null);
            view(file).setTimes(null, null, some);
            return times(file);
        });
        // Setting the access time alone can move the creation time.
        step("older, then created, then accessed", () -> {
            Path file = file();
            view(file).setTimes(older, null, null);
            view(file).setTimes(null, null, some);
            view(file).setTimes(null, some, null);
            return times(file);
        });
        step("folder", () -> {
            Path sub = Files.createDirectory(folder.resolve("sub"));
            Files.getFileAttributeView(sub, PosixFileAttributeView.class).setTimes(null, null, some);
            return times(sub);
        });
        step("unix:creationTime", () -> {
            Path file = file();
            Files.setAttribute(file, "unix:creationTime", some);
            return times(file);
        });
        step("creationTime null", () -> Files.setAttribute(folder.resolve("missing"), "creationTime", null));
        step("not a time", () -> Files.setAttribute(file(), "creationTime", "x"));
        step("closed", () -> {
            Path file = file();
            Files.setPosixFilePermissions(file, Set.of());
            try {
                view(file).setTimes(some, null, some);
                return "set";
            } finally {
                System.out.println("after closed: " + times(file).equals(times(file())));
            }
        });
        step("missing", () -> {
            view(folder.resolve("missing")).setTimes(null, null, some);
            return "set";
        });
        step("dangling", () -> {
            view(linkTo(Path.of("nowhere"))).setTimes(null, null, some);
            return "set";
        });

        Path inner = Files.createDirectory(folder.resolve("inner"));
        Files.createFile(inner.resolve("x"));
        try (SecureDirectoryStream<Path> open = (SecureDirectoryStream<Path>) Files.newDirectoryStream(inner)) {
            BasicFileAttributeView x = open.getFileAttributeView(Path.of("x"), BasicFileAttributeView.class);
            for (FileTime[] set : new FileTime[][] {{null, null, some}, {at("1950-01-01T00:00:00.5Z"), null, some},
                    {at("1950-01-01T00:00:00Z"), null, null}}) {
                step("in an open folder", () -> {
                    x.setTimes(set[0], set[1], set[2]);
                    return times(inner.resolve("x"));
                });
            }
        }
        Files.delete(inner.resolve("x"));
        try (var left = Files.list(folder)) {
            for (Path path : left.toList()) {
                Files.delete(path);
            }
        }
        Files.delete(folder);
    }
}
