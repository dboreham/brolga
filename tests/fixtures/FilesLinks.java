import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Symbolic and hard links, and the questions a program asks about them. */
public class FilesLinks {
    /**
     * A file of root's on Linux and macOS. macOS refuses to change or link it, as Linux does. For a
     * file such as {@code /etc/passwd} it asks the person at the screen first, and the call waits.
     */
    static final Path OF_ROOT = Path.of("/usr/bin/env");

    /** Whether root runs this, for whom a change to {@link #OF_ROOT} could succeed. */
    static boolean isRoot() throws IOException {
        return Files.getOwner(Path.of("f")).equals(Files.getOwner(Path.of("/")));
    }

    interface Call {
        Object run() throws Exception;
    }

    static void check(String label, Call call) {
        String result;
        try {
            result = "-> " + call.run();
        } catch (NullPointerException e) {
            result = "!! NullPointerException";
        } catch (Exception e) {
            result = "!! " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(label + " " + result);
    }

    /** What is at {@code p}, without following a link. */
    static String at(String name) {
        Path p = Path.of(name);
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            String kind = a.isSymbolicLink() ? "link -> " + Files.readSymbolicLink(p) : a.isDirectory() ? "dir"
                    : "file " + a.size();
            return name + ": " + kind + " nlink " + Files.getAttribute(p, "unix:nlink", LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return name + ": " + e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) throws Exception {
        symbolic();
        reading();
        hard();
        same();
        questions();
        removing();
    }

    static void symbolic() {
        String[][] cases = {
            { "new1", "f" }, { "new2", "d" }, { "new3", "nowhere" }, { "new4", "../outside" }, { "new5", "/etc/hostname" },
            { "new6", "a/b/c" }, { "new7", "new7" }, { "new8", "." }, { "new9", ".." }, { "new10", "f/" },
            { "new11", "./f" }, { "new12", "d/../f" }, { "new13", "a b" }, { "new14", "caf" }, { "new15", "" },
            { "new16", "/" }, { "d/inside", "../f" }, { "d/inside2", "f" },
        };
        for (String[] c : cases) {
            check("link " + c[0] + " -> " + c[1], () -> {
                Path made = Files.createSymbolicLink(Path.of(c[0]), Path.of(c[1]));
                return made + " " + at(c[0]) + " " + Files.exists(made) + " " + Files.isDirectory(made);
            });
        }
        check("link over a file", () -> Files.createSymbolicLink(Path.of("f"), Path.of("d")));
        check("link over a directory", () -> Files.createSymbolicLink(Path.of("d"), Path.of("f")));
        check("link over a link", () -> Files.createSymbolicLink(Path.of("lf"), Path.of("d")));
        check("link over a dangling link", () -> Files.createSymbolicLink(Path.of("dangling"), Path.of("d")));
        check("link over a link to itself", () -> Files.createSymbolicLink(Path.of("circle"), Path.of("d")));
        check("link in a missing folder", () -> Files.createSymbolicLink(Path.of("no/such/link"), Path.of("f")));
        check("link under a file", () -> Files.createSymbolicLink(Path.of("f/link"), Path.of("f")));
        check("link in a locked folder", () -> Files.createSymbolicLink(Path.of("locked/link"), Path.of("f")));
        check("link in a read-only folder", () -> Files.createSymbolicLink(Path.of("readonly/link"), Path.of("f")));
        check("link with an empty name", () -> Files.createSymbolicLink(Path.of(""), Path.of("f")));
        check("link at the root", () -> Files.createSymbolicLink(Path.of("/"), Path.of("f")));
        check("link with a long name", () -> Files.createSymbolicLink(Path.of("x".repeat(300)), Path.of("f")));
        check("link to a long target", () -> {
            Path p = Files.createSymbolicLink(Path.of("longtarget"), Path.of("y".repeat(4000)));
            return Files.readSymbolicLink(p).toString().length();
        });
        check("link with a name too long, target long", () -> Files.createSymbolicLink(Path.of("toolong"),
                Path.of("z/".repeat(3000))));
        check("link null link", () -> Files.createSymbolicLink(null, Path.of("f")));
        check("link null target", () -> Files.createSymbolicLink(Path.of("nulltarget"), null));
        check("link null attribute", () -> Files.createSymbolicLink(Path.of("nullattr"), Path.of("f"),
                (FileAttribute<?>) null));
        check("link with permissions", () -> Files.createSymbolicLink(Path.of("withperms"), Path.of("f"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))));
        check("link with permissions, nothing was made", () -> Files.exists(Path.of("withperms"),
                LinkOption.NOFOLLOW_LINKS));
        check("link with an attribute", () -> Files.createSymbolicLink(Path.of("withattr"), Path.of("f"),
                new FileAttribute<String>() {
                    @Override
                    public String name() {
                        return "bogus";
                    }

                    @Override
                    public String value() {
                        return "x";
                    }
                }));
        check("link with an empty attribute list", () -> Files.createSymbolicLink(Path.of("noattr"), Path.of("f"),
                new FileAttribute<?>[0]));
        check("a link is not followed by the one made over it", () -> {
            Files.createSymbolicLink(Path.of("first"), Path.of("second"));
            return Files.createSymbolicLink(Path.of("second"), Path.of("f"));
        });
        check("a chain", () -> {
            Files.createSymbolicLink(Path.of("c3"), Path.of("c2"));
            Files.createSymbolicLink(Path.of("c2"), Path.of("c1"));
            Files.createSymbolicLink(Path.of("c1"), Path.of("f"));
            return Files.readString(Path.of("c3")) + " " + Files.readSymbolicLink(Path.of("c3")) + " "
                    + Files.isRegularFile(Path.of("c3")) + " " + Files.isRegularFile(Path.of("c3"),
                    LinkOption.NOFOLLOW_LINKS);
        });
        check("writing through a link", () -> {
            Files.writeString(Path.of("new1"), "through");
            return Files.readString(Path.of("f"));
        });
        check("reading through a link in a folder", () -> Files.readString(Path.of("d/inside")));
        check("listing through a link to a folder", () -> {
            Files.createSymbolicLink(Path.of("tod"), Path.of("d"));
            try (Stream<Path> s = Files.list(Path.of("tod"))) {
                return s.map(Path::toString).sorted().collect(Collectors.toList());
            }
        });
    }

    static void reading() {
        for (String name : new String[] { "lf", "ld", "dangling", "circle", "f", "d", "nowhere", "f/under", "locked/f",
            "new1", "new4", "new5", "new15", "new16", "", "/", "hf", "pipe", "/dev/null"}) {
            check("read link " + name, () -> {
                Path target = Files.readSymbolicLink(Path.of(name));
                return target + " " + target.isAbsolute() + " " + target.getNameCount();
            });
        }
        check("read link null", () -> Files.readSymbolicLink(null));
        check("read link of a link in a link", () -> Files.readSymbolicLink(Path.of("ld/../lf")));
        check("a link to a directory is a directory", () -> Files.isDirectory(Path.of("ld")) + " "
                + Files.isDirectory(Path.of("ld"), LinkOption.NOFOLLOW_LINKS));
    }

    static void hard() throws IOException {
        String[][] cases = {
            { "h1", "f" }, { "h2", "lf" }, { "h3", "ld" }, { "h4", "d" }, { "h5", "nowhere" }, { "h6", "dangling" },
            { "h7", "circle" }, { "h8", "pipe" }, { "h9", "unreadable" }, { "h10", "locked/f" }, { "h11", "f/under" },
            { "h12", "/dev/null" }, { "h13", OF_ROOT.toString() }, { "h14", "other/f" }, { "h15", "other/lf" },
            { "h16", "other/d" }, { "h17", "empty" }, { "h18", "readonly" }, { "d/h19", "f" }, { "d/h20", "../d/inside2" },
        };
        for (String[] c : cases) {
            if (c[0].equals("h13") && isRoot()) {
                continue;
            }
            check("hard link " + c[0] + " to " + c[1], () -> {
                Path made = Files.createLink(Path.of(c[0]), Path.of(c[1]));
                return made + " " + at(c[0]) + " " + at(c[1]);
            });
        }
        check("hard link over a file", () -> Files.createLink(Path.of("f"), Path.of("hf")));
        check("hard link over itself", () -> Files.createLink(Path.of("f"), Path.of("f")));
        check("hard link over a directory", () -> Files.createLink(Path.of("d"), Path.of("f")));
        check("hard link over a link", () -> Files.createLink(Path.of("lf"), Path.of("f")));
        check("hard link over a dangling link", () -> Files.createLink(Path.of("dangling"), Path.of("f")));
        check("hard link in a missing folder", () -> Files.createLink(Path.of("no/such/link"), Path.of("f")));
        check("hard link under a file", () -> Files.createLink(Path.of("f/link"), Path.of("f")));
        check("hard link in a locked folder", () -> Files.createLink(Path.of("locked/link"), Path.of("f")));
        check("hard link in a read-only folder", () -> Files.createLink(Path.of("readonly/link"), Path.of("f")));
        check("hard link with an empty name", () -> Files.createLink(Path.of(""), Path.of("f")));
        check("hard link to an empty name", () -> Files.createLink(Path.of("toempty"), Path.of("")));
        check("hard link null link", () -> Files.createLink(null, Path.of("f")));
        check("hard link null target", () -> Files.createLink(Path.of("h30"), null));
        check("the link count", () -> Files.getAttribute(Path.of("f"), "unix:nlink"));
        check("hard links share their content", () -> {
            Files.writeString(Path.of("h1"), "shared");
            return Files.readString(Path.of("f")) + " " + Files.size(Path.of("f"));
        });
        check("hard links are the same file", () -> Files.isSameFile(Path.of("h1"), Path.of("f")) + " "
                + Files.readAttributes(Path.of("h1"), BasicFileAttributes.class).fileKey().equals(
                Files.readAttributes(Path.of("f"), BasicFileAttributes.class).fileKey()));
        check("a hard link to a symbolic link is a symbolic link", () -> Files.isSymbolicLink(Path.of("h2")));
    }

    static void same() {
        String[][] cases = {
            { "f", "f" }, { "f", "./f" }, { "f", "d/../f" }, { "f", "hf" }, { "f", "lf" }, { "lf", "lf" }, { "lf", "c1" },
            { "d", "ld" }, { "d", "." }, { "", "." }, { "d", "d/." }, { "f", "g" }, { "f", "d" }, { "dangling", "dangling" },
            { "dangling", "nowhere" }, { "nowhere", "nowhere" }, { "nowhere", "f" }, { "f", "nowhere" },
            { "nowhere", "other" }, { "circle", "circle" }, { "circle", "f" }, { "f", "circle" }, { "f/under", "f/under" },
            { "f/under", "f" }, { "locked/f", "locked/f" }, { "locked/f", "f" }, { "f", "locked/f" }, { "/", "/" },
            { "/", "/." }, { "/", "/.." }, { "/dev/null", "/dev/null" }, { "/dev/null", "/dev/zero" }, { "pipe", "pipe" },
            { "f", "other/f" }, { "other/lf", "other/f" }, { "other/lf", "f" }, { "unreadable", "unreadable" },
            { "hf", "hf" }, { "F", "f" },
        };
        for (String[] c : cases) {
            check("same " + c[0] + " and " + c[1], () -> Files.isSameFile(Path.of(c[0]), Path.of(c[1])));
        }
        check("same null first", () -> Files.isSameFile(null, Path.of("f")));
        check("same null second", () -> Files.isSameFile(Path.of("f"), null));
        check("same null both", () -> Files.isSameFile(null, null));
    }

    static void questions() {
        String[] names = { "f", "d", "lf", "ld", "dangling", "circle", "nowhere", "f/under", "locked/f", ".hidden",
            "d/.hidden", ".", "..", "./.", "d/.", "d/..", "", "/", "/.", "..x", ".x/y", "x/.y", "dir.d/", ".hiddendir",
            ".hiddendir/inside", "...", "hidden.", "new1" };
        for (String name : names) {
            Path p = Path.of(name);
            check("symbolic " + name, () -> Files.isSymbolicLink(p));
            check("hidden " + name, () -> Files.isHidden(p));
        }
        check("symbolic null", () -> Files.isSymbolicLink(null));
        check("hidden null", () -> Files.isHidden(null));
        check("hidden on an existing hidden file", () -> {
            Files.writeString(Path.of(".realhidden"), "x");
            return Files.isHidden(Path.of(".realhidden"));
        });
        check("hidden through a locked folder", () -> Files.isHidden(Path.of("locked/.x")));
        check("exists with links", () -> Files.exists(Path.of("lf")) + " " + Files.exists(Path.of("dangling")) + " "
                + Files.exists(Path.of("dangling"), LinkOption.NOFOLLOW_LINKS) + " " + Files.notExists(Path.of("dangling"))
                + " " + Files.notExists(Path.of("dangling"), LinkOption.NOFOLLOW_LINKS) + " " + Files.notExists(
                Path.of("circle")) + " " + Files.exists(Path.of("circle")));
        check("size of a link", () -> Files.size(Path.of("lf")) + " " + Files.size(Path.of("ld")));
        check("size of a dangling link", () -> Files.size(Path.of("dangling")));
    }

    static void removing() {
        check("delete a link", () -> {
            Files.delete(Path.of("lf"));
            return Files.exists(Path.of("f")) + " " + at("lf");
        });
        check("delete a link to a directory", () -> {
            Files.delete(Path.of("ld"));
            return Files.exists(Path.of("d")) + " " + at("ld");
        });
        check("delete a dangling link", () -> {
            Files.delete(Path.of("dangling"));
            return at("dangling");
        });
        check("delete a link to itself", () -> {
            Files.delete(Path.of("circle"));
            return at("circle");
        });
        check("delete a hard link", () -> {
            Files.delete(Path.of("hf"));
            return Files.exists(Path.of("f")) + " " + Files.getAttribute(Path.of("f"), "unix:nlink");
        });
        check("delete if exists on a link", () -> Files.deleteIfExists(Path.of("new1")));
        check("a link made again", () -> {
            Files.createSymbolicLink(Path.of("lf"), Path.of("f"));
            return at("lf");
        });
        check("the whole listing", () -> {
            List<String> names = new ArrayList<>();
            try (Stream<Path> s = Files.list(Path.of("."))) {
                // "other" links to a folder whose name changes from run to run.
                s.filter(p -> !p.getFileName().toString().equals("other"))
                        .forEach(p -> names.add(at(p.getFileName().toString())));
            }
            java.util.Collections.sort(names);
            return names;
        });
    }
}
