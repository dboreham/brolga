import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The conversions between file names and {@code file:} URIs. The test fills the working folder,
 * whose name is printed as {@code $CWD} because every run has its own.
 *
 * <p>With {@code URI_BYTES} set, under an ISO-8859-15 locale, it instead converts one name for
 * each byte value a name can hold. UTF-8 has no text for some of them.
 */
public class UriFiles {
    static final String[] NAMES = {
        "", ".", "..", "./", "plain.txt", "with space", "a%b", "a#b", "a?b", "a[1]", "a;b=c,d",
        "a:b", "a@b&c+d$e!f'g(h)i*j~k", "quote\"<>^`{|}", "back\\slash", "\u00e9 \u00fc",
        "\u65e5\u672c", "emoji \ud83d\ude00", "e\u0301", "\u00e9", "nbsp\u00a0x", "line\u2028x",
        "tab\there", "new\nline", "bad-\ufffd", "lone\ud800", "folder", "folder/", "folder/inner",
        "folder/.", "folder/..", "folder//inner/", "link-to-folder", "link-to-file",
        "link-to-folder/inner", "dangling", "missing", "missing/", "plain.txt/x", "/", "/tmp",
        "/tmp/", "//tmp//x//", "/dev/null", "/proc/self", "nul\0name", "x/./../y",
    };

    static final String[] URIS = {
        "file:/tmp", "file:/tmp/", "file:///tmp", "file:////a//b", "file:/", "file:///",
        "FILE:///tmp", "File:/tmp/a%2Fb", "file:/a%20b%23c%3Fd%25", "file:/%C3%A9",
        "file:/%c3%a9", "file:/%FF", "file:/%00", "file:/a/%2E%2E/b", "file:/\u00e9",
        "file:/a/../b/.", "HtTp://h/x", "mailto:a@b", "a:b", "x:/y", "file:a", "file:a/b",
        "/tmp", "tmp", "", "#f", "?q", "//h/p", "file://localhost/tmp", "file://h/tmp",
        "file://u@h:1/tmp", "file://a_b/tmp", "file:/tmp#f", "file:/tmp?q", "file:/tmp?q#f",
        "file://h/tmp?q#f", "file://?q", "file://#f",
    };

    static String cwd;

    static String visible(Object value) {
        String s = String.valueOf(value);
        s = s.replace("file:" + cwd, "file:$CWD").replace("file://" + cwd, "file://$CWD")
                .replace(cwd, "$CWD");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 32 && c < 127) {
                out.append(c);
            } else {
                out.append("\\x").append(Integer.toHexString(c)).append(';');
            }
        }
        return out.toString();
    }

    interface Call {
        Object run() throws Exception;
    }

    static void print(String label, Call call) {
        try {
            System.out.println(visible(label) + " " + visible(call.run()));
        } catch (NullPointerException e) {
            System.out.println(visible(label) + " NPE");
        } catch (Exception e) {
            System.out.println(visible(label) + " " + e.getClass().getName() + ": "
                    + visible(e.getMessage()));
        }
    }

    static void fromName(String name) {
        File file = new File(name);
        print("File.toURI " + name, () -> {
            URI u = file.toURI();
            return u + " path=" + u.getPath() + " raw=" + u.getRawPath() + " auth="
                    + u.getRawAuthority() + " back=" + new File(u).equals(file.getAbsoluteFile());
        });
        print("Path.toUri " + name, () -> {
            Path path = Path.of(name);
            URI u = path.toUri();
            return u + " path=" + u.getPath() + " raw=" + u.getRawPath() + " auth="
                    + u.getRawAuthority() + " back=" + Path.of(u).equals(path.toAbsolutePath())
                    + " " + Paths.get(u);
        });
    }

    /** The chars of ISO-8859-15 that are not the byte's own value. */
    static char latin9(int b) {
        return switch (b) {
            case 0xa4 -> '\u20ac';
            case 0xa6 -> '\u0160';
            case 0xa8 -> '\u0161';
            case 0xb4 -> '\u017d';
            case 0xb8 -> '\u017e';
            case 0xbc -> '\u0152';
            case 0xbd -> '\u0153';
            case 0xbe -> '\u0178';
            default -> (char) b;
        };
    }

    /** Every byte but 0, which no name holds, and the slash, which stands in each of these. */
    static void everyByte() {
        for (int b = 1; b < 256; b++) {
            if (b != '/') {
                String name = "/no/x" + latin9(b) + "y";
                print("byte " + b, () -> {
                    URI u = Path.of(name).toUri();
                    return u + " path=" + u.getPath() + " raw=" + u.getRawPath();
                });
            }
        }
    }

    /**
     * A folder whose relative path the system takes and whose absolute path is too long for it.
     */
    static void longPath() {
        print("long", () -> {
            Path path = Path.of("d".repeat(200));
            List<Path> made = new ArrayList<>();
            for (int i = 1; i <= 20; i++) {
                made.add(Files.createDirectory(path));
                path = path.resolve(i < 20 ? "d".repeat(200) : "e".repeat(74));
            }
            made.add(Files.createDirectory(path));
            String uri = path.toUri().toString();
            boolean absolute = Files.isDirectory(path.toAbsolutePath());
            for (int i = made.size() - 1; i >= 0; i--) {
                Files.delete(made.get(i));
            }
            return uri.substring(uri.length() - 5) + " absolute is a folder: " + absolute;
        });
    }

    static void fromUri(String label, URI u) {
        print("new File " + label, () -> new File(u).getPath());
        print("Path.of " + label, () -> Path.of(u));
        print("Paths.get " + label, () -> Paths.get(u));
    }

    public static void main(String[] args) throws URISyntaxException {
        cwd = System.getProperty("user.dir");
        if (System.getenv("URI_BYTES") != null) {
            everyByte();
            return;
        }
        for (String name : NAMES) {
            fromName(name);
        }
        String[] entries = new File(".").list();
        Arrays.sort(entries);
        for (String entry : entries) {
            fromName(entry);
        }
        for (File file : new File("folder").listFiles()) {
            print("listed", () -> file.toURI());
        }
        for (String text : URIS) {
            fromUri(text, URI.create(text));
        }
        // Path.of keeps a trailing slash of this form on the JVM, in a path that then equals no
        // other, so only File is compared.
        print("new File trailing", () -> new File(URI.create("file:////a//b//")).getPath());
        fromUri("empty path", URI.create("file://?q").resolve(""));
        fromUri("built", new URI("file", null, "/a b/\u00e9#?", null));
        fromUri("resolved", Path.of("folder").toUri().resolve("inner"));
        fromUri("relativized", Path.of("").toUri().relativize(Path.of("folder/inner").toUri()));
        print("File null", () -> new File((URI) null));
        print("Path null", () -> Path.of((URI) null));
        print("Paths null", () -> Paths.get((URI) null));
        longPath();
    }
}
