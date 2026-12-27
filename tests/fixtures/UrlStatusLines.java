import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;

/**
 * What {@code getResponseCode} and {@code getResponseMessage} read from the status line of a program's own connection, and
 * which calls they make.
 */
public class UrlStatusLines {
    static final class Own extends HttpURLConnection {
        final String line;
        final Throwable failure;
        final StringBuilder calls = new StringBuilder();

        Own(URL url, String line, Throwable failure) {
            super(url);
            this.line = line;
            this.failure = failure;
        }

        @Override
        public String getHeaderField(int n) {
            calls.append(" field(").append(n).append(')');
            return n == 0 ? line : null;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            calls.append(" stream");
            switch (failure) {
                case IOException e -> throw e;
                case RuntimeException e -> throw e;
                case Error e -> throw e;
                case null, default -> { }
            }
            return InputStream.nullInputStream();
        }

        @Override
        public void disconnect() { }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {
            calls.append(" connect");
        }
    }

    interface Call {
        Object run() throws IOException;
    }

    static String of(Call call) {
        try {
            return String.valueOf(call.run());
        } catch (IOException | RuntimeException | Error e) {
            return e.toString();
        }
    }

    static void show(String line, Throwable failure) throws Exception {
        Own own = new Own(URI.create("http://h.example/").toURL(), line, failure);
        System.out.print("[" + (line == null ? "null" : line.replace("\t", "\\t")) + "]" + (failure == null ? "" : " with " + failure) + ": ");
        System.out.print(of(own::getResponseCode) + own.calls);
        own.calls.setLength(0);
        System.out.print(" | " + of(own::getResponseMessage) + own.calls);
        own.calls.setLength(0);
        System.out.println(" | again " + of(own::getResponseCode) + own.calls);
    }

    public static void main(String[] args) throws Exception {
        String[] lines = {null, "", " ", "200", "HTTP/1.1", "HTTP/1.1 ", "HTTP/1.1  ", "HTTP/1.1 200", "HTTP/1.1 200 ", "HTTP/1.1 200  ", "HTTP/1.1 200 OK",
            "HTTP/1.1 200  OK", "HTTP/1.1 200 Not at all", "HTTP/1.1 200 OK ", "HTTP/1.1  200 OK", "HTTP/1.1\t200\tOK", "HTTP/1.1 200\tOK", "HTTP/1.1 2x0 OK", "HTTP/1.1 OK",
            "HTTP/1.1 -5 Odd", "HTTP/1.1 -1 Odd", "HTTP/1.1 +7 Odd", "HTTP/1.1 0 Zero", "HTTP/1.1 99999999999 Long", "HTTP/1.1 2000 Four", "HTTP/1.1 \u0662\u0660\u0660 Digits",
            "HTTP/1.0 404 Gone", "HTTP/1.9 200 OK", "HTTP/1. 200 OK", "HTTP/1.", "HTTP/1", "HTTP/1 200 OK", "HTTP/1.1.1 200 OK", "HTTP/1.x y 200 OK", "HTTP/2 200 OK", "HTTP/2.0 200 OK", "HTTP/3 200",
            "HTTP/0.9 200 OK", "http/1.1 200 OK", "Http/1.1 200 OK", " HTTP/1.1 200 OK", "ICY 200 OK", "SHOUTCAST/1.1 200 OK", "HTTPS/1.1 200 OK", "HTTP/11 200 OK"};
        for (String line : lines) {
            show(line, null);
        }
        for (Throwable failure : new Throwable[] {new IOException("gone"), new IllegalStateException("state"), new AssertionError("error")}) {
            for (String line : new String[] {null, "", "HTTP/1.1 500 Broken", "HTTP/1.1 500", "HTTP/2 500 Broken", "HTTP/1.1 x Broken"}) {
                show(line, failure);
            }
        }
    }
}
