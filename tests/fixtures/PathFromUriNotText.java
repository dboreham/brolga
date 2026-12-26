import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Escapes whose bytes are not text in the charset of file names. A JVM keeps the bytes of a
 * {@code file:///} URI where this refuses them, so the test lists the expected output.
 */
public class PathFromUriNotText {
    static final String[] URIS = {
        "file:///no/%FF", "file:///no/%FE", "file:///no/%E9", "file:///no/%ED%A0%80",
        "file:///no/%C0%AF", "file:///no/%FF/", "file:////no/%FF", "file:///%FF/%00",
        "file:///no/%C3%A9", "file:///no/%EF%BF%BD", "file:///no/a+%41",
        // These forms lose the bytes on a JVM too and are not refused for them.
        "file:/no/%FF", "FILE:///no/%FF",
    };

    interface Call {
        Object run();
    }

    static void print(String label, Call call) {
        try {
            System.out.println(label + " " + call.run());
        } catch (IllegalArgumentException e) {
            // An InvalidPathException's message ends in the name, which may not be ASCII.
            String message = e.getClass() == IllegalArgumentException.class ? ": " + e.getMessage() : "";
            System.out.println(label + " " + e.getClass().getSimpleName() + message);
        }
    }

    public static void main(String[] args) {
        for (String text : URIS) {
            URI uri = URI.create(text);
            print("Path.of " + text, () -> Path.of(uri).toUri());
            print("Paths.get " + text, () -> Paths.get(uri).toUri());
            print("File " + text, () -> new File(uri).toPath().toUri());
        }
    }
}
