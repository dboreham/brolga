import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;

/** What {@code getHeaderFieldDate} reads from a program's own connection, over HTTP and otherwise, and which fields it asks for. */
public class UrlHeaderDates {
    static String value;
    static final StringBuilder CALLS = new StringBuilder();

    static String answer(String name) {
        CALLS.append(' ').append(name);
        return value;
    }

    static final class Http extends HttpURLConnection {
        Http(URL url) {
            super(url);
        }

        @Override
        public String getHeaderField(String name) {
            return answer(name);
        }

        @Override
        public void disconnect() { }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {
            CALLS.append(" connect");
        }
    }

    static final class Other extends URLConnection {
        Other(URL url) {
            super(url);
        }

        @Override
        public String getHeaderField(String name) {
            return answer(name);
        }

        @Override
        public void connect() {
            CALLS.append(" connect");
        }
    }

    static String read(URLConnection connection, String name) {
        CALLS.setLength(0);
        String result;
        try {
            result = String.valueOf(connection.getHeaderFieldDate(name, -7));
        } catch (RuntimeException e) {
            result = e.toString();
        }
        return result + CALLS;
    }

    public static void main(String[] args) throws IOException {
        URL url = URI.create("http://h.example/").toURL();
        String day = "Thu, 01 Jan 2026 10:20:30";
        String[] values = {null, "", " ", "GMT", "x", day, day + " GMT", day + " gmt", day + " Gmt", day + " UTC", day + " utc", day + " UT", day + " Z",
            day + " PST", day + " EST", day + " PDT", day + " +0100", day + " -0800", day + " GMT+0100", day + " GMT-0100", day + " GMT+1", day + "GMT", "GMT " + day,
            "GMT, 01 Jan 2026 10:20:30", day + " GMT GMT", day + " (GMT)", day + " (xGMTx)", day + " PST (gmt)", day + " (a comment)", day + " PST (GMT)", day + " XYZ",
            "Thursday, 01-Jan-26 10:20:30 GMT", "Thursday, 01-Jan-26 10:20:30", "Thu Jan  1 10:20:30 2026", "Thu Jan  1 10:20:30 2026 GMT",
            "1 Jan 2026", "1 Jan 2026 GMT", "1/2/2026", "1/2/2026 10:20", "2026-01-01T10:20:30Z", "1767262830", "Thu, 32 Jan 2026 10:20:30 GMT",
            "Thu, 01 Jan 2026 25:20:30 GMT", "Fri, 01 Jan 2026 10:20:30 GMT", "Thu, 01 Foo 2026 10:20:30 GMT", "Thu, 01 Jan 70 00:00:00 GMT", "Thu, 01 Jan 1960 00:00:00 GMT"};
        for (String each : values) {
            value = each;
            System.out.println("[" + each + "] http " + read(new Http(url), "Date") + " | other " + read(new Other(url), "Date"));
        }
        value = day;
        for (String name : new String[] {null, "", "date", "Last-Modified"}) {
            System.out.println(name + ": " + read(new Http(url), name) + " | " + read(new Other(url), name));
        }
        Http http = new Http(url);
        CALLS.setLength(0);
        System.out.println(http.getDate() + " " + http.getExpiration() + " " + http.getLastModified() + CALLS);
    }
}
