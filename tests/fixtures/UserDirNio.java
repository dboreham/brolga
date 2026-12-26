import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Relative paths when the program is started with {@code -Duser.dir} set to a folder other than
 * its working directory. {@code java.nio.file} resolves every relative path against that folder,
 * and {@code java.io.File} reports it in {@code getAbsolutePath} but opens against the working
 * directory. {@code MODE} picks {@code nio}, {@code canonical}, or {@code missing}, for a
 * {@code -Duser.dir} that names no folder yet.
 */
public class UserDirNio {
    public static void main(String[] args) throws Exception {
        String base = System.getProperty("user.dir");
        switch (System.getenv("MODE")) {
            case "nio" -> nio(base);
            case "missing" -> missing(base);
            case "canonical" -> {
                System.out.println("canonical: " + show(new File("x").getCanonicalPath(), base));
            }
            default -> throw new IllegalArgumentException("mode");
        }
    }

    static void missing(String base) throws IOException {
        Path made = Path.of("a/b");
        System.out.println("made: " + (Files.createDirectories(made) == made) + " " + Files.isDirectory(made));
        Files.createSymbolicLink(Path.of("dangling"), Path.of("nowhere"));
        try {
            Files.createDirectories(Path.of("dangling"));
        } catch (IOException e) {
            System.out.println("dangling: " + e.getClass().getName() + " " + show(e.getMessage(), base));
        }
    }

    static void nio(String base) throws IOException {
        Path logs = Path.of("out/logs");
        Files.createDirectories(logs);
        Files.write(logs.resolve("x.txt"), "nio".getBytes());
        System.out.println("read back: " + Files.readString(Path.of("out/logs/x.txt")));
        System.out.println("absolute: " + show(logs.toAbsolutePath(), base));
        System.out.println("real: " + show(Path.of("out/logs/x.txt").toRealPath(), base));
        System.out.println("exists: " + Files.exists(Path.of("out/logs/x.txt")));
        System.out.println("directory: " + Files.isDirectory(Path.of("out")));
        try (OutputStream out = new FileOutputStream("io.txt")) {
            out.write(1);
        }
        System.out.println("io sees its file: " + new File("io.txt").exists());
        System.out.println("nio sees it: " + Files.exists(Path.of("io.txt")));
        System.out.println("io absolute: " + show(new File("io.txt").getAbsolutePath(), base));
        // A file that exists only in the working directory is outside the folder the paths name.
        System.out.println("outside exists: " + Files.exists(Path.of("outside.txt")));
        try {
            System.out.println("outside real: " + Path.of("outside.txt").toRealPath());
        } catch (IOException e) {
            System.out.println("outside real: " + e.getClass().getName() + " " + show(e.getMessage(), base));
        }
        try {
            Files.readString(Path.of("outside.txt"));
        } catch (IOException e) {
            System.out.println("outside read: " + e.getClass().getName() + " " + show(e.getMessage(), base));
        }
        Files.delete(Path.of("out/logs/x.txt"));
        System.out.println("deleted: " + !Files.exists(Path.of("out/logs/x.txt")));
    }

    static String show(Object text, String base) {
        return String.valueOf(text).replace(base, "<base>");
    }
}
