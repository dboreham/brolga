import java.io.*;
import java.net.*;
import java.util.function.Consumer;

/** A factory set after content was asked for, through a method reference. */
public class UrlContentLateFactory {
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

    static void ask(String type) {
        System.out.println(type);
        try {
            Object content = new Typed(type).getContent();
            if (content instanceof String made) {
                System.out.println("  " + made);
            }
        } catch (IOException e) {
            // Images and sounds are not supported here, so only who is asked is compared.
        }
    }

    public static void main(String[] args) {
        String[] early = {"image/gif", "audio/basic", "q/unknown", "text/plain", "TEXT/HTML",
                "Image/Png", "q/early; a=b"};
        for (String type : early) {
            ask(type);
        }
        Consumer<ContentHandlerFactory> set = URLConnection::setContentHandlerFactory;
        set.accept(type -> {
            System.out.println("  factory asked " + type);
            return new ContentHandler() {
                @Override
                public Object getContent(URLConnection connection) {
                    return "made " + type;
                }
            };
        });
        for (String type : early) {
            ask(type);
        }
        for (String type : new String[] {"q/early", "IMAGE/GIF", "Q/Unknown", "image/png",
                "text/html", "q/later"}) {
            ask(type);
        }
    }
}
