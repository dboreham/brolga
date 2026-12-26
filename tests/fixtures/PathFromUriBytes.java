import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What {@code Path.of(URI)} and {@code new File(URI)} make of escapes under an ISO-8859-15 locale,
 * where a name's bytes and their UTF-8 reading differ.
 */
public class PathFromUriBytes {
    static final String[] URIS = {
        "file:///no/x%E9y", "file:///no/x%e9y", "file:///no/%A4", "file:///no/x%C3%A9y",
        "file:/no/x%E9y", "file:/no/x%C3%A9y", "FILE:///no/x%E9y", "file:///no/x\u00e9y",
        "file:///no/x\u00e9%E9y", "file:///no/x\u00e9%C3%A9y", "file:///\u20ac/%A4",
        "file:///no/a%2Fb%41%20", "file:///no/%00", "file:///no/x%E9y/", "file:/no/x%E9y/",
        "file:////a//%C3%A9", "file:///no/%FF%80", "file:/no/%00", "file:///%00/\u00e9",
        "file:///\u00e9/%00",
    };

    static final String[] NAMES = {"/no/x\u00e9y", "/no/\u20ac", "/no/a b#"};

    interface Call {
        Object run() throws Exception;
    }

    static String visible(Object value) {
        StringBuilder out = new StringBuilder();
        for (char c : String.valueOf(value).toCharArray()) {
            if (c >= 32 && c < 127) {
                out.append(c);
            } else {
                out.append("\\x").append(Integer.toHexString(c)).append(';');
            }
        }
        return out.toString();
    }

    static void print(String label, Call call) {
        try {
            System.out.println(visible(label) + " " + visible(call.run()));
        } catch (Exception e) {
            System.out.println(visible(label) + " " + e.getClass().getName() + ": " + visible(e.getMessage()));
        }
    }

    public static void main(String[] args) throws Exception {
        for (String text : URIS) {
            URI uri = URI.create(text);
            print("Path.of " + text, () -> Path.of(uri));
            print("new File " + text, () -> new File(uri).getPath());
        }
        for (String name : NAMES) {
            Path path = Path.of(name);
            File file = new File(name);
            print(name + " Path back", () -> path.toUri() + " " + Path.of(path.toUri()).equals(path));
            print(name + " File back", () -> new File(file.toURI()).equals(file));
            print(name + " Path of File's", () -> Path.of(file.toURI()).equals(path));
            print(name + " File of Path's", () -> new File(path.toUri()).getPath());
        }
        // A directory's URI ends in a slash.
        Path directory = Files.createTempDirectory("d\u00e9");
        URI uri = directory.toUri();
        System.out.println(uri.toString().endsWith("/") + " " + Path.of(uri).equals(directory));
        System.out.println(new File(directory.toFile().toURI()).equals(directory.toFile()));
        Files.delete(directory);
    }
}
