import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/** Prints what the JVM's createDirectories and getAttribute do. Run in an empty folder. */
public class FilesCreateProbe {
    interface Act { Object run() throws Exception; }
    static StringBuilder log = new StringBuilder();

    static void p(String label, Act a) {
        String here = Path.of("").toAbsolutePath().toString();
        String out;
        try {
            out = "-> " + a.run();
        } catch (FileSystemException e) {
            out = "!! " + e.getClass().getSimpleName() + " file=" + e.getFile() + " other=" + e.getOtherFile()
                    + " reason=" + e.getReason();
        } catch (Exception e) {
            out = "!! " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(label + " " + out.replace(here, "HERE") + (log.length() == 0 ? "" : " | " + log));
        log.setLength(0);
    }

    static FileAttribute<Object> attr(String name, Object value) {
        return new FileAttribute<Object>() {
            public String name() { log.append("name "); return name; }
            public Object value() { log.append("value "); return value; }
        };
    }

    static FileAttribute<?> perms(String s) {
        return attr("posix:permissions", PosixFilePermissions.fromString(s));
    }

    static String mode(String p) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(Path.of(p)));
    }

    static void make(String path, FileAttribute<?>... a) {
        p("make [" + (path.length() > 60 ? path.substring(0, 20) + "..." : path) + "]", () -> {
            Path given = Path.of(path);
            Path made = Files.createDirectories(given, a);
            return (made == given) + " " + made + " isDirectory=" + Files.isDirectory(made);
        });
    }

    static void tree() {
        p("tree", () -> {
            try (var s = Files.walk(Path.of(""))) {
                return s.map(Path::toString).sorted().toList();
            }
        });
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("dots")) {
            Files.createFile(Path.of("f"));
            for (String path : new String[] {"f/x/..", "f/x/../y", "f/x/../..", "a1/../a2/..", "b1/b2/../.."}) {
                make(path, perms("rwx------"));
            }
            make("c1/..", perms("rwx------"));
            tree();
            return;
        }
        if (args.length > 0) {
            make("u1/u2/u3");
            tree();
            return;
        }
        Files.createFile(Path.of("f"));
        Files.createDirectory(Path.of("d"));
        Files.createSymbolicLink(Path.of("ld"), Path.of("d"));
        Files.createSymbolicLink(Path.of("lf"), Path.of("f"));
        Files.createSymbolicLink(Path.of("dangling"), Path.of("nowhere"));
        Files.createSymbolicLink(Path.of("loop"), Path.of("loop"));
        for (String path : new String[] {"", ".", "..", "/", "d", "d/", "f", "ld", "lf", "dangling", "loop", "f/a", "f/a/b/c",
            "lf/a/b", "dangling/a", "dangling/a/b", "loop/a", "loop/a/b", "ld/x", "ld/y/z", "d/a/b/c", "new/..", "n2/.",
            "n3/../n4", "n5/n6/../n7", "f/..", "f/../g", "d/../h/i", "j//k///l/", "/proc/version/a", "/proc/nope/a",
            "x".repeat(300), "m1/" + "x".repeat(300), "m2/" + "x".repeat(300) + "/z"}) {
            make(path);
        }
        make(Path.of("abs/one/two").toAbsolutePath().toString());
        make(Path.of("f/one").toAbsolutePath().toString());
        tree();
        Files.createDirectory(Path.of("ro"));
        Files.setPosixFilePermissions(Path.of("ro"), PosixFilePermissions.fromString("r-xr-xr-x"));
        Files.createDirectory(Path.of("none"));
        Files.createDirectory(Path.of("none/in"));
        Files.setPosixFilePermissions(Path.of("none"), PosixFilePermissions.fromString("---------"));
        for (String path : new String[] {"ro", "ro/a", "ro/a/b", "ro/a/b/c", "none", "none/in", "none/a", "none/a/b", "none/in/a"}) {
            make(path);
        }
        System.out.println("# attributes");
        make("p1", perms("rwx--x---"));
        make("p2/a", perms("rwx--x---"));
        p("modes", () -> mode("p2") + " " + mode("p2/a"));
        make("p3/a/b/c", perms("rwxr-x---"));
        p("modes", () -> mode("p3") + " " + mode("p3/a/b/c"));
        make("p4/a/b/c/d", perms("rwxrwxrwx"));
        p("modes", () -> mode("p4") + " " + mode("p4/a/b/c/d"));
        make("d", perms("rwx------"));
        make("f", perms("rwx------"));
        make("ro/q", perms("rwx------"));
        make("w1/a", perms("r-x------"));
        p("modes", () -> mode("w1"));
        make("w2", perms("r--------"));
        make("e1/a", attr("x:y", 1));
        make("d", attr("x:y", 1));
        make("f", attr("x:y", 1));
        make("f/a", attr("x:y", 1));
        make("e2/a", perms("rwx------"), attr("x:y", 1));
        make("e3/a", attr("posix:permissions", "text"));
        make("d", attr("posix:permissions", "text"));
        make("e4/a", (FileAttribute<?>) null);
        p("null array", () -> Files.createDirectories(Path.of("e5"), (FileAttribute<?>[]) null));
        p("null path", () -> Files.createDirectories(null));
        p("after", () -> Files.exists(Path.of("e1")) + " " + Files.exists(Path.of("e2")) + " " + Files.exists(Path.of("e3")));
        make("t1/t2/t3", perms("rwx------"), perms("rwxr-----"));
        p("modes", () -> mode("t1") + " " + mode("t1/t2/t3"));
        Files.setPosixFilePermissions(Path.of("none"), PosixFilePermissions.fromString("rwx------"));

        System.out.println("# getAttribute");
        String[] names = {"size", "*", "basic:*", "size,isDirectory", "size,", ",", "", ":", ":size", "basic:", "bogus",
            "posix:bogus", "owner:size", "owner:*", "owner:owner", "acl:owner", "acl:*", "acl:", "acl:bogus", "a:b:c",
            "basic:size:x", "SIZE", " size", "unix:*,mode", "posix:size", "unix:nlink"};
        for (String name : names) {
            p("get f [" + name + "]", () -> Files.getAttribute(Path.of("f"), name));
            p("get missing [" + name + "]", () -> Files.getAttribute(Path.of("nowhere"), name));
            p("get null option [" + name + "]", () -> Files.getAttribute(Path.of("f"), name, (LinkOption) null));
        }
        p("get null path, bad name", () -> Files.getAttribute(null, "bogus"));
        p("get null path, null name", () -> Files.getAttribute(null, null));
        p("get null name, missing", () -> Files.getAttribute(Path.of("nowhere"), null));
        p("get null name, null option", () -> Files.getAttribute(Path.of("f"), null, (LinkOption) null));
        p("get null options, bad view", () -> Files.getAttribute(Path.of("f"), "acl:x", (LinkOption[]) null));
        p("get f/x", () -> Files.getAttribute(Path.of("f/x"), "size"));
        p("get dangling", () -> Files.getAttribute(Path.of("dangling"), "size"));
        p("get dangling nofollow", () -> Files.getAttribute(Path.of("dangling"), "size", LinkOption.NOFOLLOW_LINKS));
        p("get loop", () -> Files.getAttribute(Path.of("loop"), "size"));
        p("get empty path", () -> Files.getAttribute(Path.of(""), "isDirectory"));
    }
}
