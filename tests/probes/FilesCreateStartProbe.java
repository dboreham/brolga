import java.io.IOException;
import java.nio.file.*;

/**
 * Prints what the JVM's createDirectories does with each argument, one a line: whether it returned,
 * or the exception and the name it holds.
 */
public class FilesCreateStartProbe {
    public static void main(String[] args) throws IOException {
        String here = System.getProperty("user.dir");
        for (String path : args) {
            String out;
            try {
                Files.createDirectories(Path.of(path));
                out = "made";
            } catch (FileSystemException e) {
                out = e.getClass().getSimpleName() + " " + e.getFile() + " " + e.getReason();
            }
            System.out.println("[" + path + "] " + out.replace(here, "HERE"));
        }
    }
}
