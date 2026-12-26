import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;

/**
 * Prints what the JVM's createDirectories does with dots in the missing part and with names the
 * system refuses below a folder that exists. Run in an empty folder.
 */
public class FilesCreateLevelsProbe {
    static String here;

    static void make(String path) {
        String out;
        try {
            Path given = Path.of(path);
            Path made = Files.createDirectories(given);
            out = "-> " + (made == given) + " isDirectory=" + Files.isDirectory(made);
        } catch (FileSystemException e) {
            out = "!! " + e.getClass().getSimpleName() + " file=" + e.getFile() + " reason=" + e.getReason();
        } catch (Exception e) {
            out = "!! " + e.getClass().getName();
        }
        String shown = path.length() > 60 ? path.substring(0, 12) + "..." + path.substring(path.length() - 6) : path;
        System.out.println("[" + shown + "] " + out.replace(here, "HERE").replaceAll("x{20,}", "x*"));
    }

    public static void main(String[] args) throws IOException {
        // Everything happens one level down, so that `..` cannot leave the empty folder.
        here = Path.of("").toAbsolutePath().toString();
        Files.createFile(Path.of("f"));
        Files.createDirectory(Path.of("d"));
        Files.createSymbolicLink(Path.of("dangling"), Path.of("nowhere"));
        Files.createSymbolicLink(Path.of("loop"), Path.of("loop"));
        String x = "x".repeat(300);
        for (String path : new String[] {"a/./..", "b/c/./..", "p/q/../..", "r/s/../../t", "u/./v", "w/..",
            "f/.", "f/..", "f/./g", "f/x/..", "f/x/../y", "f/x/./..", "f/x/../..", "f/../g", "f/x/y/../z",
            "d/..", "d/x/..", "d/x/../y", "d/x/../..", "d/x/../../d", "m/../f", "m/../f/g", "m/../dangling",
            "m/../dangling/a", "m/../loop", "m/../loop/a", "m/../d", "dangling/.", "dangling/..", "dangling/a/..",
            "loop/.", "loop/..", "d/" + x, "d/" + x + "/y", "d/y/" + x, x, x + "/..", "n/" + x + "/..",
            "o/" + x + "/../k", "e/g/f/../../h"}) {
            make(path);
        }
        try (var s = Files.walk(Path.of(""))) {
            System.out.println(s.map(Path::toString).sorted().toList().toString().replaceAll("x{20,}", "x*"));
        }
    }
}
