import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where OpenJDK 25 gets a content type on macOS, which has no /etc/mime.types.
 *
 * <p>Found with it on macOS 27.2: a name with one dot gets the type the system has for the extension
 * (text/rtf), and a name with more dots the type from OpenJDK's own list (application/rtf). An extension
 * that the system has no type for, such as .rar, gets the list's answer too. The case of the extension
 * does not matter, nor does the file, which need not exist.
 *
 * <p>Run: java tests/probes/MacContentTypes.java [extension]...
 */
public class MacContentTypes {
    public static void main(String[] args) throws Exception {
        String[] extensions = args.length > 0 ? args
                : new String[] {"bin", "gz", "m4a", "rtf", "RTF", "wav", "rar", "txt", "heic", "yaml", "php"};
        for (String extension : extensions) {
            System.out.println(extension + ": " + Files.probeContentType(Path.of("x." + extension)) + ", with two dots "
                    + Files.probeContentType(Path.of("x.y." + extension)));
        }
    }
}
