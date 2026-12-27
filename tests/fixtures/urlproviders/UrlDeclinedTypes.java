import java.io.*;
import java.net.*;

/** Listed factories that decline a type, in a program that sets no factory of its own. */
public class UrlDeclinedTypes {
    public static class First implements ContentHandlerFactory {
        @Override
        public ContentHandler createContentHandler(String type) {
            System.out.println("    . First asked " + type);
            return null;
        }
    }

    public static class Second implements ContentHandlerFactory {
        @Override
        public ContentHandler createContentHandler(String type) {
            System.out.println("    . Second asked " + type);
            return null;
        }
    }

    static final class Typed extends URLConnection {
        final String type;

        Typed(String type) {
            super((URL) null);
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
            return new ByteArrayInputStream("abc".getBytes());
        }
    }

    public static void main(String[] args) throws IOException {
        for (String type : new String[] {"t/x", "t/x", "t/x; a=b", "T/X", "text/plain",
                "text/plain", "image/bmp", "image/bmp"}) {
            System.out.println(type);
            new Typed(type).getContent();
        }
    }
}
