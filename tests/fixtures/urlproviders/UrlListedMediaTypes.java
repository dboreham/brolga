import java.io.*;
import java.net.*;

/** A listed factory that has a handler for every type, asked for images and sounds. */
public class UrlListedMediaTypes {
    static ContentHandler named(String name) {
        return new ContentHandler() {
            @Override
            public Object getContent(URLConnection connection) {
                return name;
            }
        };
    }

    public static class Listed implements ContentHandlerFactory {
        @Override
        public ContentHandler createContentHandler(String type) {
            System.out.println("    . listed asked " + type);
            return named("listed " + type);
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

    static void ask(String type) throws IOException {
        System.out.println(type);
        try {
            if (new Typed(type).getContent() instanceof String made) {
                System.out.println("  " + made);
            }
        } catch (UnknownServiceException e) {
            // Images and sounds are not supported here, so only who answers is compared.
        }
    }

    public static void main(String[] args) throws IOException {
        String[] early = {"image/gif", "image/png", "image/jpeg", "image/x-xbitmap",
                "image/x-xpixmap", "audio/basic", "audio/wav", "audio/x-wav", "audio/x-aiff"};
        for (String type : early) {
            ask(type);
            ask(type + "; a=b");
        }
        for (String type : new String[] {"IMAGE/GIF", "image/bmp", "audio/mpeg", "text/plain"}) {
            ask(type);
        }
        URLConnection.setContentHandlerFactory(type -> {
            System.out.println("    . set asked " + type);
            return type.equals("audio/aiff") ? named("set " + type) : null;
        });
        for (String type : early) {
            ask(type);
        }
        ask("audio/aiff");
        ask("audio/aiff");
    }
}
