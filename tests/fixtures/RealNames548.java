import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * {@code toRealPath} for names written in another case or Unicode form than they are stored in. A file
 * system that tells them apart has no such file, which is an answer too.
 */
public class RealNames548 {
    private static String ascii(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            out.append(c < 128 ? String.valueOf(c) : "<" + Integer.toHexString(c) + ">");
        }
        return out.toString();
    }

    private static Path root;

    private static void show(String path, LinkOption... options) {
        String said;
        try {
            said = root.resolve(path).toRealPath(options).toString();
        } catch (IOException e) {
            said = e.getClass().getSimpleName() + " " + e.getMessage();
        }
        System.out.println(ascii(path) + (options.length > 0 ? " itself: " : ": ")
                + ascii(said.replace(root.toString(), "ROOT")));
    }

    private static void mode(String path, String mode) throws IOException {
        Files.setPosixFilePermissions(root.resolve(path), PosixFilePermissions.fromString(mode));
    }

    public static void main(String[] args) throws IOException {
        root = Files.createTempDirectory("names").toRealPath();
        String composed = "caf" + (char) 0xe9;
        String decomposed = "cafe" + (char) 0x301;
        String[] made = {"Sub", "Sub/" + composed, "Sub/" + composed + "/Inner", "Sub/two-" + decomposed};
        for (String name : made) {
            Files.createDirectory(root.resolve(name));
        }
        Files.createFile(root.resolve("Sub/" + composed + "/Inner/File.TXT"));
        Files.createSymbolicLink(root.resolve("Link"), Path.of("Sub"));
        Files.createSymbolicLink(root.resolve("Sub/Up"), Path.of(".."));
        for (String path : new String[] {"Sub", "sub", "SUB/" + decomposed + "/inner/file.txt", "Sub/" + composed,
                "sub/TWO-" + composed, "Link", "link", "link/" + composed, "LINK/../sub", "Link/..", "sub/..", "sub/up",
                "sub/UP/sub", "sub/up/../sub", "Sub/" + composed + "/../" + composed, "sub/missing", "missing/..",
                "sub/" + composed + "/inner/file.txt/..", "sub/" + composed + "/inner/file.txt/x", "./sub/./.",
                "sub/missing/../" + composed}) {
            show(path);
            show(path, LinkOption.NOFOLLOW_LINKS);
        }
        for (String path : new String[] {"/", "/..", "/DEV", "/dev/null", "/USR/bin"}) {
            show(path, LinkOption.NOFOLLOW_LINKS);
        }

        // A folder that may be searched and not listed.
        Files.createDirectories(root.resolve("Search/In"));
        mode("Search/In", "--x--x--x");
        mode("Search", "--x--x--x");
        for (String path : new String[] {"Search/In", "search/in", "SEARCH", "Search/In/..", "Search/no"}) {
            show(path);
            show(path, LinkOption.NOFOLLOW_LINKS);
        }
        mode("Search", "---------");
        show("Search/In", LinkOption.NOFOLLOW_LINKS);
        mode("Search", "rwx------");

        for (String name : new String[] {"Search/In", "Search", "Sub/Up", "Link", "Sub/" + composed + "/Inner/File.TXT",
                made[3], made[2], made[1], made[0], ""}) {
            Files.delete(root.resolve(name));
        }
    }
}
