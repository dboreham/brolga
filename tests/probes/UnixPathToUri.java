import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;

/// What Path.toUri gives for each byte of a name, and where it looks for a directory.
///
/// With the argument `bytes`, one name per byte value in the locale's charset, which should be a
/// single-byte one. With `names`, the paths that follow are converted as they are.
///
/// Run by tests/probes/unix_path_to_uri.sh.
public class UnixPathToUri {
    static String visible(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= 32 && c < 127) {
                out.append(c);
            } else {
                out.append("\\x").append(Integer.toHexString(c)).append(';');
            }
        }
        return out.toString();
    }

    public static void main(String[] args) throws Exception {
        String charset = System.getProperty("sun.jnu.encoding");
        System.out.println("charset " + charset);
        if (args[0].equals("bytes")) {
            for (int b = 1; b < 256; b++) {
                String name = new String(new byte[] {(byte) b}, Charset.forName(charset));
                try {
                    URI u = Path.of("/no/x" + name + "y").toUri();
                    System.out.println(Integer.toHexString(b) + " " + visible(u.toString())
                            + " path " + visible(u.getPath()));
                } catch (Exception e) {
                    System.out.println(Integer.toHexString(b) + " " + e);
                }
            }
            // The other category of java.net.URI: does the quoting constructor leave these?
            StringBuilder high = new StringBuilder("/");
            for (char c = 0x180; c < 0x200; c++) {
                high.append(c);
            }
            URI u = new URI("file", null, high.toString(), null);
            System.out.println("U+0180..U+01FF left as they are: "
                    + u.getRawPath().equals(high.toString()));
            return;
        }
        for (int i = 1; i < args.length; i++) {
            Path path = Path.of(args[i]);
            try {
                URI u = path.toUri();
                System.out.println(visible(args[i].length() > 60 ? "long" : args[i]) + " -> "
                        + visible(u.toString().length() > 200 ? "long, ends "
                                + u.toString().substring(u.toString().length() - 8) : u.toString())
                        + " isDirectory=" + Files.isDirectory(path) + " absolute isDirectory="
                        + Files.isDirectory(path.toAbsolutePath()) + " authority="
                        + u.getRawAuthority() + " same=" + u.equals(URI.create(u.toString()))
                        + " ssp starts " + u.getRawSchemeSpecificPart().substring(0, 3));
            } catch (Throwable t) {
                System.out.println(visible(args[i]) + " " + t);
            }
        }
    }
}
