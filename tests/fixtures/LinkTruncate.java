import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** An open that must not follow a link refuses it and leaves the link's file as it was. */
public class LinkTruncate {
    interface Action {
        String run() throws IOException;
    }

    static void check(String what, Action action) {
        try {
            System.out.println(what + " -> " + action.run());
        } catch (IOException e) {
            String name = e.getClass().getName();
            System.out.println(what + " !! " + name);
        }
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("linktruncate");
        Path file = dir.resolve("file");
        Path link = dir.resolve("link");
        Files.writeString(file, "keep");
        Files.createSymbolicLink(link, Path.of("file"));
        System.out.println("is a link -> " + Files.isSymbolicLink(link));
        check("nofollow input", () -> {
            try (InputStream in = Files.newInputStream(link, LinkOption.NOFOLLOW_LINKS)) {
                return "opened";
            }
        });
        check("nofollow truncate", () -> {
            try (OutputStream out = Files.newOutputStream(link, LinkOption.NOFOLLOW_LINKS,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                return "opened";
            }
        });
        check("after nofollow truncate", () -> Files.readString(file));
        check("nofollow create truncate", () -> {
            try (OutputStream out = Files.newOutputStream(link, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                return "opened";
            }
        });
        check("after nofollow create truncate", () -> Files.readString(file));
        check("nofollow write", () -> {
            try (OutputStream out = Files.newOutputStream(link, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                return "opened";
            }
        });
        check("nofollow append", () -> {
            try (OutputStream out = Files.newOutputStream(link, StandardOpenOption.APPEND,
                    LinkOption.NOFOLLOW_LINKS)) {
                return "opened";
            }
        });
        check("after nofollow write and append", () -> Files.readString(file));
        check("still a link", () -> String.valueOf(Files.isSymbolicLink(link)));
        // Through the link, without the option, the file is emptied and written.
        check("follow truncate", () -> {
            try (OutputStream out = Files.newOutputStream(link, StandardOpenOption.TRUNCATE_EXISTING)) {
                out.write('n');
                return "written";
            }
        });
        check("after follow truncate", () -> Files.readString(file));
        check("link after follow truncate", () -> String.valueOf(Files.isSymbolicLink(link)));
        Files.delete(link);
        Files.delete(file);
        Files.delete(dir);
        System.out.println("removed -> " + !Files.exists(dir));
    }
}
