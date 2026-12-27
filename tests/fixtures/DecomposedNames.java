import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * Files whose names are stored in a decomposed Unicode form, and the form in which each call gives
 * them. On macOS a folder finds a name in either form, and {@code java.io.File} composes it.
 */
public class DecomposedNames {
    static final String[] NAMES = {
        "fe\u0301", // composes
        "g\u00e9", // composed already
        "k\u1112\u1161\u11ab", // a Hangul syllable
        "o\u2126", // composes to another single character
        "q\u0915\u093c", // excluded from composition
        "s\u0301e\u0323\u0302", // two composed letters, one with two marks
        "l\ufb01", // a ligature, which only a compatibility form splits
        "r\ud834\udd57\ud834\udd65", // outside the BMP, and excluded
    };

    interface Call {
        Object run() throws IOException;
    }

    static String text(Object value) {
        StringBuilder out = new StringBuilder();
        for (char c : String.valueOf(value).toCharArray()) {
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }

    static void print(String what, Call call) {
        String result;
        try {
            result = text(call.run());
        } catch (IOException e) {
            result = e.getClass().getName();
        }
        System.out.println(what + ": " + result);
    }

    static List<String> sorted(Stream<Path> paths) {
        try (paths) {
            return paths.map(Path::toString).sorted().toList();
        }
    }

    static String last(File file) {
        return file.getName();
    }

    public static void main(String[] args) throws IOException {
        File folder = new File("de\u0301");
        System.out.println(folder.mkdir());
        for (String name : NAMES) {
            Files.createFile(folder.toPath().resolve(name));
        }
        Files.createSymbolicLink(Path.of("link"), Path.of("de\u0301/fe\u0301"));

        print("list", () -> {
            String[] names = folder.list();
            Arrays.sort(names);
            return Arrays.toString(names);
        });
        print("list with a filter", () -> Arrays.toString(folder.list((in, name) -> name.equals("f\u00e9"))));
        print("listFiles", () -> {
            File[] files = folder.listFiles();
            Arrays.sort(files);
            return Arrays.toString(files);
        });
        for (File file : folder.listFiles()) {
            if (!file.exists()) {
                System.out.println("no file " + text(file));
            }
        }
        print("list of no folder", () -> new File(folder, "none").list());

        print("Files.list", () -> sorted(Files.list(folder.toPath())));
        print("Files.walk", () -> sorted(Files.walk(folder.toPath())));
        print("newDirectoryStream", () -> {
            List<String> names = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder.toPath(), "f*")) {
                stream.forEach(path -> names.add(path.getFileName().toString()));
            }
            return names;
        });

        for (String name : new String[] {"de\u0301/fe\u0301", "de\u0301/f\u00e9", "d\u00e9/g\u00e9", "link",
                "de\u0301/none-e\u0301", "none-e\u0301/xe\u0301", "none-e\u0301/../ye\u0301"}) {
            File file = new File(name);
            print(text(name) + " canonical", () -> last(file.getCanonicalFile()));
            print(text(name) + " canonical parent", () -> {
                File parent = file.getCanonicalFile().getParentFile();
                return parent.equals(new File("").getCanonicalFile()) ? "the working folder" : last(parent);
            });
            print(text(name) + " absolute", () -> last(file.getAbsoluteFile()));
            print(text(name) + " real", () -> file.toPath().toRealPath().getFileName());
            print(text(name) + " real, no links",
                    () -> file.toPath().toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName());
        }
        print("readSymbolicLink", () -> Files.readSymbolicLink(Path.of("link")));

        // mkdirs makes the canonical path, and mkdir the path as given.
        System.out.println(new File("me\u0301/ne\u0301").mkdirs());
        print("made", () -> sorted(Files.walk(Path.of("")).filter(path -> path.toString().startsWith("m"))));
    }
}
