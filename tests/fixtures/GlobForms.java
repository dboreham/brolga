import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.PatternSyntaxException;

/** Globs and names in different Unicode forms, which macOS takes for the same. */
public class GlobForms {
    static final String[] NAMES = {
        "f\u00e9", "fe\u0301", "fe", "F\u00c9", "\u2126", "\u03a9", "\ud55c", "\u1112\u1161\u11ab", "\ufb01", "fi",
        "e\u0323\u0301", "e\u0301\u0323", "\u1eb9\u0301", "\u212b", "\u00c5", "a/fe\u0301",
    };

    static final String[] GLOBS = {
        "f\u00e9", "fe\u0301", "f?", "f??", "f???", "f[\u00e9]", "f[\u00e9]*", "f[!e]", "f[a-z]?",
        "f{\u00e9,x}", "f{e\u0301,x}", "f\\\u00e9", "???", "\ud55c", "\u1112\u1161\u11ab", "\u1eb9\u0301",
        "e\u0301\u0323", "[\uac00-\ud7a3]", "F\u00e9", "\u2126", "\u212b", "\ufb01", "a/f\u00e9", "**\u00e9", "**/f?",
        // Refused, and the message has the text as it was given.
        "fe\u0301[", "fe\u0301[z-a]", "[e\u0301", "fe\u0301{a", "[e\u0301-f]", "fe\u0301\\",
    };

    static String text(String value) {
        StringBuilder out = new StringBuilder();
        for (char c : value.toCharArray()) {
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }

    public static void main(String[] args) throws IOException {
        for (String glob : GLOBS) {
            StringBuilder line = new StringBuilder(text(glob)).append(":");
            try {
                PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
                for (String name : NAMES) {
                    if (matcher.matches(Path.of(name))) {
                        line.append(' ').append(text(name));
                    }
                }
            } catch (PatternSyntaxException e) {
                line.append(' ').append(text(e.getMessage())).append(' ').append(e.getIndex());
            }
            System.out.println(line);
        }

        // Each bracket lists K twice in Form C. This ends only if none of them tries both.
        PathMatcher repeated = FileSystems.getDefault().getPathMatcher("glob:" + "[K\u212a]".repeat(40) + "x");
        System.out.println("40 brackets: " + repeated.matches(Path.of("K".repeat(40) + "y"))
                + " " + repeated.matches(Path.of("K".repeat(40) + "x")));

        Path folder = Files.createDirectory(Path.of("folder"));
        for (String name : new String[] {"xe\u0301.txt", "y\u00e9.txt", "ze.txt"}) {
            Files.createFile(folder.resolve(name));
        }
        for (String glob : new String[] {"*\u00e9.txt", "*e\u0301.txt", "?\u00e9*", "?e.*"}) {
            List<String> found = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder, glob)) {
                stream.forEach(path -> found.add(text(path.getFileName().toString())));
            }
            found.sort(null);
            System.out.println(text(glob) + " in the folder: " + found);
        }
    }
}
