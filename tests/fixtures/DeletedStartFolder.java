import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/** A program started in a folder that was deleted: only what needs the folder fails. */
public class DeletedStartFolder {
    static void show(String what, Callable<Object> call) {
        try {
            System.out.println(what + ": " + call.call());
        } catch (Throwable thrown) {
            System.out.println(what + ": " + thrown);
        }
    }

    public static void main(String[] args) {
        show("os", () -> System.getProperty("os.name"));
        show("user.dir", () -> System.getProperty("user.dir"));
        show("user.dir or", () -> System.getProperty("user.dir", "none"));
        show("absolute", () -> new File("a").getAbsolutePath());
        show("empty", () -> new File("").getAbsolutePath());
        show("absoluteFile", () -> new File("a").getAbsoluteFile());
        show("canonical", () -> new File("a").getCanonicalPath());
        show("toUri", () -> new File("a").toURI());
        show("toAbsolutePath", () -> Path.of("a").toAbsolutePath());
        show("path toUri", () -> Path.of("a").toUri());
        show("toRealPath", () -> Path.of(".").toRealPath());
        show("already absolute", () -> new File("/a").getAbsolutePath() + " " + Path.of("/a").toAbsolutePath());
        show("exists", () -> new File("a").exists() + " " + Files.exists(Path.of("a")));
        show("write", () -> Files.writeString(Path.of("a"), "x"));
        System.setProperty("user.dir", "/elsewhere");
        show("set", () -> System.getProperty("user.dir"));
    }
}
