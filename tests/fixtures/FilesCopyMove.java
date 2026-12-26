import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Makes one copy or move per line of the file {@code cases} and prints what each returns or throws.
 * Line n works in folder {@code c<n>}; a path starting {@code other/} is on another file system.
 */
public class FilesCopyMove {
    static final CopyOption CUSTOM = new CopyOption() {
        @Override
        public String toString() {
            return "CUSTOM";
        }
    };

    public static void main(String[] args) throws IOException {
        List<String> cases = Files.readAllLines(Path.of("cases"));
        for (int n = 0; n < cases.size(); n++) {
            System.out.println(cases.get(n) + " -> " + run("c" + n, cases.get(n).split(" ")));
        }
    }

    static Path in(String folder, String path) {
        return path.startsWith("other/")
                ? Path.of("other", folder).resolve(path.substring("other/".length()))
                : Path.of(folder).resolve(path);
    }

    static CopyOption option(String name) {
        return switch (name) {
            case "REPLACE_EXISTING" -> StandardCopyOption.REPLACE_EXISTING;
            case "COPY_ATTRIBUTES" -> StandardCopyOption.COPY_ATTRIBUTES;
            case "ATOMIC_MOVE" -> StandardCopyOption.ATOMIC_MOVE;
            case "NOFOLLOW_LINKS" -> LinkOption.NOFOLLOW_LINKS;
            case "CUSTOM" -> CUSTOM;
            case "NULL" -> null;
            default -> throw new AssertionError(name);
        };
    }

    static final class Boom extends Error {
        Boom() {
            super("boom");
        }
    }

    /** Gives one byte, then fails with what {@code name} says. */
    static InputStream failing(String name) {
        return new InputStream() {
            private int calls;

            @Override
            public int read() {
                throw new AssertionError("read in blocks");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (calls++ > 0) {
                    switch (name) {
                        case "failing-stream" -> throw new IOException("boom");
                        case "throwing-stream" -> throw new IllegalStateException("boom");
                        default -> throw new Boom();
                    }
                }
                b[off] = 'a';
                return 1;
            }
        };
    }

    static String run(String folder, String[] words) {
        String operation = words[0];
        Path target = in(folder, words[2]);
        CopyOption[] options = new CopyOption[words.length - 3];
        for (int i = 0; i < options.length; i++) {
            options[i] = option(words[i + 3]);
        }
        try {
            switch (operation) {
                case "copy":
                    return returned(Files.copy(in(folder, words[1]), target, options), target);
                case "move":
                    return returned(Files.move(in(folder, words[1]), target, options), target);
                case "stream":
                    InputStream bytes = new ByteArrayInputStream(new byte[] {'s', 't', 'r'});
                    return "copied " + Files.copy(bytes, target, options);
                case "delete":
                    Files.delete(target);
                    return "deleted";
                case "write":
                    Files.writeString(target, "new");
                    return "written";
                case "failing-stream":
                case "throwing-stream":
                case "error-stream":
                    return "copied " + Files.copy(failing(operation), target, options);
                default:
                    throw new AssertionError(operation);
            }
        } catch (NullPointerException e) {
            return "NullPointerException";
        } catch (IOException | RuntimeException | Boom e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static String returned(Path result, Path target) {
        return result == target ? "ok" : "ok, returned " + result;
    }
}
