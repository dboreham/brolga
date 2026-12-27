package java.net;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A file or a folder, which reads as its names, one to a line. The names are ordered without
 * regard to case. The header fields are taken when the first of them is asked for (fixture
 * {@code UrlFile}).
 */
final class FileUrlConnection extends URLConnection {
    private final String path;
    private final File file;
    private InputStream in;
    /** Whether the fields below hold what the file had. */
    private boolean described;
    private long length;
    private long modified;
    private final List<String> names = new ArrayList<>();
    private final List<String> values = new ArrayList<>();

    FileUrlConnection(URL url) {
        super(url);
        path = decode(url.getPath());
        // An empty path is the working folder.
        file = new File(path.isEmpty() ? "." : path);
    }

    /** The path with its escapes taken as UTF-8. */
    private static String decode(String text) {
        if (text.indexOf('%') < 0) {
            return text;
        }
        byte[] plain = text.getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[plain.length];
        int length = 0;
        for (int i = 0; i < plain.length; i++) {
            if (plain[i] != '%') {
                bytes[length++] = plain[i];
                continue;
            }
            int high = i + 2 < plain.length ? Character.digit(plain[i + 1], 16) : -1;
            int low = high < 0 ? -1 : Character.digit(plain[i + 2], 16);
            if (low < 0) {
                throw new IllegalArgumentException("Malformed escape pair: " + text);
            }
            bytes[length++] = (byte) (high * 16 + low);
            i += 2;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, length))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Error decoding percent encoded characters");
        }
    }

    @Override
    public void connect() throws IOException {
        if (connected) {
            return;
        }
        if (file.isDirectory()) {
            String[] entries = file.list();
            if (entries == null) {
                throw new FileNotFoundException(path + " exists, but is not accessible");
            }
            Arrays.sort(entries, String.CASE_INSENSITIVE_ORDER);
            StringBuilder listing = new StringBuilder();
            for (String entry : entries) {
                listing.append(entry).append('\n');
            }
            in = new ByteArrayInputStream(listing.toString().getBytes());
        } else {
            in = new BufferedInputStream(new FileInputStream(path.isEmpty() ? "." : path));
        }
        connected = true;
    }

    /** Takes the header fields, if the file can be opened. */
    private void describe() {
        try {
            connect();
        } catch (IOException ignored) {
            return;
        }
        if (described) {
            return;
        }
        described = true;
        length = file.length();
        modified = file.lastModified();
        if (file.isDirectory()) {
            add("content-type", "text/plain");
            return;
        }
        String type = guessContentTypeFromName(path);
        if (type != null) {
            add("content-type", type);
        }
        add("content-length", Long.toString(length));
        add("last-modified", httpDate(modified));
    }

    private static String httpDate(long millis) {
        ZonedDateTime time = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(millis), ZoneOffset.UTC);
        String day = time.getDayOfWeek().name();
        String month = time.getMonth().name();
        return day.charAt(0) + day.substring(1, 3).toLowerCase(java.util.Locale.ROOT) + ", "
                + two(time.getDayOfMonth()) + " " + month.charAt(0)
                + month.substring(1, 3).toLowerCase(java.util.Locale.ROOT) + " " + time.getYear()
                + " " + two(time.getHour()) + ":" + two(time.getMinute()) + ":"
                + two(time.getSecond()) + " GMT";
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : Integer.toString(n);
    }

    private void add(String name, String value) {
        names.add(name);
        values.add(value);
    }

    /** A file takes no request properties: they are checked, and read back as none. */
    @Override
    public String getRequestProperty(String key) {
        super.getRequestProperty(key);
        return null;
    }

    @Override
    public Map<String, List<String>> getRequestProperties() {
        super.getRequestProperties();
        return Collections.emptyMap();
    }

    @Override
    public String getHeaderField(String name) {
        describe();
        for (int i = names.size() - 1; i >= 0; i--) {
            if (names.get(i).equalsIgnoreCase(name)) {
                return values.get(i);
            }
        }
        return null;
    }

    @Override
    public String getHeaderField(int n) {
        describe();
        return n >= 0 && n < values.size() ? values.get(n) : null;
    }

    @Override
    public String getHeaderFieldKey(int n) {
        describe();
        return n >= 0 && n < names.size() ? names.get(n) : null;
    }

    @Override
    public Map<String, List<String>> getHeaderFields() {
        describe();
        Map<String, List<String>> map = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            map.put(names.get(i), List.of(values.get(i)));
        }
        return Collections.unmodifiableMap(map);
    }

    /** The name's type, else the first bytes', else {@code content/unknown}. */
    @Override
    public String getContentType() {
        String known = getHeaderField("content-type");
        if (known != null) {
            return known;
        }
        if (file.isDirectory()) {
            return "text/plain";
        }
        // A described file's path has had its turn.
        String type = described ? null : guessContentTypeFromName(path);
        if (type == null) {
            type = guessContentTypeFromName(url.getFile());
        }
        if (type == null && connected) {
            try {
                type = guessContentTypeFromStream(in);
            } catch (IOException ignored) {
                // A closed stream says nothing.
            }
        }
        if (type == null) {
            type = "content/unknown";
        }
        if (described) {
            add("content-type", type);
        }
        return type;
    }

    @Override
    public long getContentLengthLong() {
        describe();
        return described ? length : file.length();
    }

    @Override
    public long getLastModified() {
        describe();
        return described ? modified : file.lastModified();
    }

    @Override
    public InputStream getInputStream() throws IOException {
        connect();
        return in;
    }
}
