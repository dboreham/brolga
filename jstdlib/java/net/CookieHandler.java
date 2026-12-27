package java.net;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** What an HTTP client asks for cookies and tells of them. */
public abstract class CookieHandler {
    private static volatile CookieHandler current;

    public CookieHandler() {}

    public static synchronized CookieHandler getDefault() {
        return current;
    }

    public static synchronized void setDefault(CookieHandler cHandler) {
        current = cHandler;
    }

    public abstract Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders)
            throws IOException;

    public abstract void put(URI uri, Map<String, List<String>> responseHeaders)
            throws IOException;
}
