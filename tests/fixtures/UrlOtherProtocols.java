import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;

/** Addresses that parse and have no connection here, and a handler of the program's own for one. */
public class UrlOtherProtocols {
    interface Call {
        Object run() throws IOException;
    }

    static void show(String what, Call call) {
        try {
            System.out.println("  " + what + ": " + call.run());
        } catch (IOException failed) {
            System.out.println("  " + what + ": ! " + failed);
        }
    }

    static final class Own extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL url) {
            return new URLConnection(url) {
                @Override
                public void connect() {}

                @Override
                public InputStream getInputStream() {
                    return new ByteArrayInputStream(url.getPath().getBytes());
                }
            };
        }
    }

    public static void main(String[] args) throws Exception {
        for (String address : new String[] {
            "jar:file:/none.jar!/entry", "ftp://127.0.0.1:1/file", "FTP://127.0.0.1:1/file",
            "jrt:/java.base/java/lang/Object.class", "jmod:/java.base"
        }) {
            URL url = URI.create(address).toURL();
            System.out.println(address);
            show("open", url::openConnection);
            show("open without a proxy", () -> url.openConnection(Proxy.NO_PROXY));
            show("stream", url::openStream);
            show("content", url::getContent);
        }

        URL own = URL.of(URI.create("ftp://127.0.0.1:1/own"), new Own());
        try (InputStream in = own.openStream()) {
            System.out.println("own handler: " + new String(in.readAllBytes()));
        }
    }
}
