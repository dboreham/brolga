import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;

/** Where connections differ from the JVM on purpose; the expected output is this library's. */
public class UrlConnectionDifferences {
    static final class Typed extends URLConnection {
        private final String type;

        Typed(String type) {
            super(null);
            this.type = type;
        }

        @Override
        public void connect() {}

        @Override
        public String getContentType() {
            return type;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(new byte[0]);
        }
    }

    public static void main(String[] args) throws Exception {
        for (String type : new String[] {"image/gif", "image/png", "image/jpeg", "image/x-xbitmap",
                "image/x-xpixmap", "audio/basic", "audio/wav", "audio/x-wav", "audio/x-aiff",
                "audio/aiff", "image/gif;x=y"}) {
            try {
                System.out.println(new Typed(type).getContent());
            } catch (Exception e) {
                System.out.println(e);
            }
        }
        // A folder's names are ordered without regard to case, and by no locale's collation.
        Path folder = Files.createTempDirectory("order");
        for (String name : new String[] {"b", "C", "a", "_x", "1", "Z", ".h"}) {
            Files.createFile(folder.resolve(name));
        }
        URL url = folder.toUri().toURL();
        System.out.print(new String(url.openStream().readAllBytes()));
    }
}
