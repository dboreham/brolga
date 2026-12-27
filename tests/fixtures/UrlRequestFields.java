import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * Which request fields a program can set, over every registered or specified field name: in its
 * document's spelling and in lower case, by both setters, with five values. One line for each
 * name that is not sent and read back as set, and a count for the rest. Then which of them, and
 * which of a cookie handler's and an authenticator's, go on after a redirect.
 */
public class UrlRequestFields {
    /** IANA's field name and message header registries, as far as the RFCs' names go. */
    static final String NAMES = """
        A-IM Accept Accept-Additions Accept-CH Accept-Charset Accept-Datetime Accept-Encoding Accept-Features
        Accept-Language Accept-Patch Accept-Post Accept-Ranges Accept-Signature Access-Control
        Access-Control-Allow-Credentials Access-Control-Allow-Headers Access-Control-Allow-Methods
        Access-Control-Allow-Origin Access-Control-Allow-Private-Network Access-Control-Expose-Headers
        Access-Control-Max-Age Access-Control-Request-Headers Access-Control-Request-Method
        Access-Control-Request-Private-Network Age Allow ALPN Alt-Svc Alt-Used Alternates AMP-Cache-Transform
        Apply-To-Redirect-Ref Authentication-Control Authentication-Info Authorization Available-Dictionary
        C-Ext C-Man C-Opt C-PEP C-PEP-Info Cache-Control Cache-Status Cache-Group-Invalidation Cache-Groups
        Cal-Managed-ID CalDAV-Timezones Capsule-Protocol CDN-Cache-Control CDN-Loop Cert-Not-After
        Cert-Not-Before Clear-Site-Data Client-Cert Client-Cert-Chain Close CMCD-Object CMCD-Request
        CMCD-Session CMCD-Status CMSD-Dynamic CMSD-Static Concealed-Auth-Export Configuration-Context
        Connection Content-Base Content-Digest Content-Disposition Content-Encoding Content-ID
        Content-Language Content-Length Content-Location Content-MD5 Content-Range Content-Script-Type
        Content-Security-Policy Content-Security-Policy-Report-Only Content-Style-Type
        Content-Transfer-Encoding Content-Type Content-Version Cookie Cookie2 Cross-Origin-Embedder-Policy
        Cross-Origin-Embedder-Policy-Report-Only Cross-Origin-Opener-Policy
        Cross-Origin-Opener-Policy-Report-Only Cross-Origin-Resource-Policy CTA-Common-Access-Token DASL Date
        DAV Default-Style Delta-Base Deprecation Depth Derived-From Destination Differential-ID
        Dictionary-ID Digest DPoP DPoP-Nonce Early-Data EDIINT-Features ETag Expect Expect-CT Expires Ext
        Forwarded From GetProfile Hobareg Host HTTP2-Settings If If-Match If-Modified-Since If-None-Match
        If-Range If-Schedule-Tag-Match If-Unmodified-Since IM Include-Referred-Token-Binding-ID Isolation
        Keep-Alive Label Last-Event-ID Last-Modified Link Link-Template Location Lock-Token Man
        Max-Forwards Memento-Datetime Meter Method-Check Method-Check-Expires MIME-Version Negotiate NEL
        OData-EntityId OData-Isolation OData-MaxVersion OData-Version Opt Optional-WWW-Authenticate
        Ordering-Type Origin Origin-Agent-Cluster OSCORE OSLC-Core-Version Overwrite P3P PEP PEP-Info
        Permissions-Policy PICS-Label Ping-From Ping-To Position Pragma Prefer Preference-Applied Priority
        ProfileObject Protocol Protocol-Info Protocol-Query Protocol-Request Proxy-Authenticate
        Proxy-Authentication-Info Proxy-Authorization Proxy-Connection Proxy-Features Proxy-Instruction
        Proxy-Status Public Public-Key-Pins Public-Key-Pins-Report-Only Range Redirect-Ref Referer
        Referer-Root Referrer-Policy Refresh Repeatability-Client-ID Repeatability-First-Sent
        Repeatability-Request-ID Repeatability-Result Replay-Nonce Reporting-Endpoints Repr-Digest
        Retry-After Safe Schedule-Reply Schedule-Tag Sec-CH-UA Sec-CH-UA-Arch Sec-CH-UA-Bitness
        Sec-CH-UA-Full-Version Sec-CH-UA-Full-Version-List Sec-CH-UA-Mobile Sec-CH-UA-Model
        Sec-CH-UA-Platform Sec-CH-UA-Platform-Version Sec-Fetch-Dest Sec-Fetch-Mode Sec-Fetch-Site
        Sec-Fetch-User Sec-GPC Sec-Purpose Sec-Token-Binding Sec-WebSocket-Accept Sec-WebSocket-Extensions
        Sec-WebSocket-Key Sec-WebSocket-Protocol Sec-WebSocket-Version Security-Scheme Server
        Server-Timing Set-Cookie Set-Cookie2 SetProfile Signature Signature-Input SLUG SoapAction
        Status-URI Strict-Transport-Security Sunset Surrogate-Capability Surrogate-Control TCN TE Timeout
        Timing-Allow-Origin Tk Topic Traceparent Tracestate Trailer Transfer-Encoding TTL Upgrade
        Upgrade-Insecure-Requests Urgency URI Use-As-Dictionary User-Agent Variant-Vary Vary Via
        Want-Content-Digest Want-Digest Want-Repr-Digest Warning WWW-Authenticate X-Content-Type-Options
        X-Forwarded-For X-Forwarded-Host X-Forwarded-Proto X-Frame-Options X-Requested-With X-XSS-Protection
        """;

    static final String[] VALUES = {"v1", "close", "keep-alive", "trailers", "0"};

    static String head(InputStream in) throws IOException {
        var head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            int c = in.read();
            if (c < 0) {
                throw new EOFException();
            }
            head.append((char) c);
        }
        return head.toString();
    }

    /** Answers every request with its own head. */
    static URL serve() throws IOException {
        var listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        var accepting = new Thread(() -> {
            try {
                while (true) {
                    var socket = listener.accept();
                    var one = new Thread(() -> {
                        try (socket) {
                            var in = new BufferedInputStream(socket.getInputStream());
                            while (true) {
                                var head = head(in);
                                var answer = "HTTP/1.1 200 OK\r\nContent-Length: " + head.length() + "\r\n\r\n" + head;
                                socket.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                            }
                        } catch (IOException ended) {
                        }
                    });
                    one.setDaemon(true);
                    one.start();
                }
            } catch (IOException ignored) {
            }
        });
        accepting.setDaemon(true);
        accepting.start();
        return URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/").toURL();
    }

    /** "as set", or what differs: the fields of this name sent, and what the two getters say. */
    static String observe(URL url, String name, String value, boolean add) {
        try {
            var c = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            if (add) {
                c.addRequestProperty(name, value);
            } else {
                c.setRequestProperty(name, value);
            }
            var one = c.getRequestProperty(name);
            var all = new TreeMap<String, List<String>>();
            c.getRequestProperties().forEach((key, values) -> {
                if (key.equalsIgnoreCase(name)) {
                    all.put(key, values);
                }
            });
            var sent = new ArrayList<String>();
            for (var line : new String(c.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1).split("\r\n")) {
                if (line.regionMatches(true, 0, name + ":", 0, name.length() + 1)) {
                    sent.add(line);
                }
            }
            if (sent.equals(List.of(name + ": " + value)) && value.equals(one)
                    && all.equals(Map.of(name, List.of(value)))) {
                return "as set";
            }
            return ("sent " + sent + " get " + one + " all " + all).replace("127.0.0.1:" + url.getPort(), "H")
                    .replace(name, "N").replace(value, "V");
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    static final List<String> HEADS = new CopyOnWriteArrayList<>();
    static volatile int status;
    static volatile String location;

    static int redirector() throws IOException {
        var listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        var accepting = new Thread(() -> {
            try {
                while (true) {
                    var socket = listener.accept();
                    var one = new Thread(() -> {
                        try (socket) {
                            var in = new BufferedInputStream(socket.getInputStream());
                            while (true) {
                                var head = head(in);
                                for (var line : head.split("\r\n")) {
                                    if (line.equalsIgnoreCase("Content-Length: 1")) {
                                        in.readNBytes(1);
                                    }
                                }
                                HEADS.add(head);
                                String answer;
                                if (head.split(" ")[1].equals("/private") && !head.contains("Basic ")) {
                                    answer = "401 Who\r\nWWW-Authenticate: Basic realm=\"r\"";
                                } else if (location != null) {
                                    answer = status + " Moved\r\nLocation: " + location;
                                    location = null;
                                } else {
                                    answer = "200 OK";
                                }
                                socket.getOutputStream().write(("HTTP/1.1 " + answer + "\r\nContent-Length: 0\r\n\r\n")
                                        .getBytes(StandardCharsets.ISO_8859_1));
                            }
                        } catch (IOException ended) {
                        }
                    });
                    one.setDaemon(true);
                    one.start();
                }
            } catch (IOException ignored) {
            }
        });
        accepting.setDaemon(true);
        accepting.start();
        return listener.getLocalPort();
    }

    static Map<String, String> fields(String head) {
        var fields = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        var lines = head.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            fields.merge(lines[i].substring(0, colon), lines[i].substring(colon + 1).strip(), (a, b) -> a + " + " + b);
        }
        return fields;
    }

    static void follow(String label, int code, String method, int port, String path, String target, boolean all) throws Exception {
        HEADS.clear();
        status = code;
        location = target;
        var c = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + path).toURL().openConnection(Proxy.NO_PROXY);
        if (all) {
            for (var name : NAMES.strip().split("\\s+")) {
                c.setRequestProperty(name, "v1");
            }
        }
        if (method.equals("POST")) {
            c.setDoOutput(true);
            c.getOutputStream().write('p');
        }
        var result = String.valueOf(c.getResponseCode());
        var before = fields(HEADS.get(HEADS.size() - 2));
        var after = fields(HEADS.get(HEADS.size() - 1));
        var dropped = new ArrayList<String>();
        var changed = new ArrayList<String>();
        before.forEach((name, value) -> {
            var now = after.get(name);
            if (now == null) {
                dropped.add(name);
            } else if (!now.equals(value) && !name.equalsIgnoreCase("Host")) {
                changed.add(name + "=" + now);
            }
        });
        var kept = new ArrayList<>(before.keySet());
        kept.removeAll(dropped);
        var added = new ArrayList<>(after.keySet());
        added.removeIf(before::containsKey);
        System.out.println(label + " " + code + " " + method + ": " + result + ", " + HEADS.getLast().split(" ")[0]
                + ", " + (before.size() - dropped.size()) + " of " + before.size() + " kept, "
                + (dropped.size() > before.size() / 2 ? "only " + kept : "dropped " + dropped)
                + ", changed " + changed + ", added " + added);
    }

    static void redirects() throws Exception {
        int port = redirector();
        int other = redirector();
        String[][] targets = {
            {"same place", "/from"},
            {"other path", "/to/there"},
            {"other port", "http://127.0.0.1:" + other + "/from"},
            {"other host", "http://localhost:" + port + "/from"},
        };
        for (var target : targets) {
            for (int code : new int[] {301, 302, 303, 307}) {
                for (var method : new String[] {"GET", "POST"}) {
                    follow(target[0], code, method, port, "/from", target[1], true);
                }
            }
        }
        CookieHandler.setDefault(new CookieHandler() {
            @Override
            public Map<String, List<String>> get(URI uri, Map<String, List<String>> fields) {
                return Map.of("Cookie", List.of("jar=" + uri.getHost() + uri.getPath()));
            }

            @Override
            public void put(URI uri, Map<String, List<String>> fields) { }
        });
        for (var target : targets) {
            follow("handler's cookie, " + target[0], 302, "GET", port, "/from", target[1], false);
        }
        CookieHandler.setDefault(null);
        Authenticator.setDefault(new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication("u", "p".toCharArray());
            }
        });
        for (var target : targets) {
            follow("authenticator, " + target[0], 302, "GET", port, "/private", target[1].replace("/from", "/open"), false);
        }
    }

    public static void main(String[] args) throws Exception {
        var url = serve();
        var names = NAMES.strip().split("\\s+");
        int usual = 0;
        for (var name : names) {
            var seen = new LinkedHashMap<String, List<String>>();
            for (var spelling : new String[] {name, name.toLowerCase(Locale.ROOT)}) {
                for (boolean add : new boolean[] {false, true}) {
                    for (var value : VALUES) {
                        var how = (spelling.equals(name) ? "" : "lower ") + (add ? "add " : "set ") + value;
                        seen.computeIfAbsent(observe(url, spelling, value, add), key -> new ArrayList<>()).add(how);
                    }
                }
            }
            if (seen.size() == 1 && seen.containsKey("as set")) {
                usual++;
                continue;
            }
            var line = new StringBuilder(name).append(':');
            seen.forEach((what, hows) -> line.append(' ').append(what).append(hows.size() == 20 ? " always;" : " for " + hows + ";"));
            System.out.println(line);
        }
        System.out.println(names.length + " names, " + usual + " sent and read back as set");
        redirects();
        System.exit(0);
    }
}
