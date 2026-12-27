import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * How long an idle connection is kept when the server or a networking property says, and the
 * character set of Basic credentials.
 */
public class UrlHttpLimits {
    static final StringBuffer log = new StringBuffer();
    static volatile String extra = "";
    static volatile String challenge;

    static int serve() throws IOException {
        var listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        var accepting = new Thread(() -> {
            try {
                for (int n = 1;; n++) {
                    var socket = listener.accept();
                    int number = n;
                    var one = new Thread(() -> {
                        try (socket) {
                            var in = socket.getInputStream();
                            while (true) {
                                var head = new StringBuilder();
                                while (!head.toString().endsWith("\r\n\r\n")) {
                                    int c = in.read();
                                    if (c < 0) {
                                        return;
                                    }
                                    head.append((char) c);
                                }
                                var answer = "200 OK" + extra;
                                if (challenge != null) {
                                    int at = head.indexOf("Basic ");
                                    if (at < 0) {
                                        answer = "401 Who\r\nWWW-Authenticate: " + challenge;
                                    } else {
                                        var sent = head.substring(at + 6, head.indexOf("\r\n", at));
                                        log.append(' ').append(HexFormat.of().formatHex(Base64.getDecoder().decode(sent)));
                                    }
                                } else {
                                    log.append(" c").append(number);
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

    static void get(String url, Proxy proxy) throws IOException {
        var c = (HttpURLConnection) URI.create(url).toURL().openConnection(proxy);
        c.getResponseCode();
        c.getInputStream().close();
    }

    static void twice(String label, String field, long pause, boolean proxied) throws Exception {
        extra = field;
        log.setLength(0);
        int port = serve();
        var proxy = proxied ? new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", port)) : Proxy.NO_PROXY;
        var url = proxied ? "http://nohost.invalid/" : "http://127.0.0.1:" + port + "/";
        get(url, proxy);
        Thread.sleep(pause);
        get(url, proxy);
        System.out.println(label + ":" + log);
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("http.keepAlive.time.server", "1");
        System.setProperty("http.keepAlive.time.proxy", "4");
        twice("the server's property, soon", "", 200, false);
        twice("the server's property, later", "", 2000, false);
        twice("the proxy's property, soon", "", 2000, true);
        twice("the proxy's property, later", "", 5500, true);
        var named = "\r\nConnection: keep-alive\r\nKeep-Alive: ";
        twice("a longer time stated", named + "max=9, TIMEOUT=30", 2000, false);
        twice("no time at all stated", named + "timeout=0", 200, false);
        twice("no number stated", named + "timeout=x", 200, false);
        // Without Connection naming it, the field is not for this connection.
        twice("a time that Connection does not name", "\r\nKeep-Alive: timeout=30", 2000, false);
        Authenticator.setDefault(new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication("j\u00fcrgen", "p\u00e4\u20ac".toCharArray());
            }
        });
        for (var parameters : new String[] {"", ", charset=\"UTF-8\"", ", charset=utf-8", ", charset=US-ASCII"}) {
            challenge = "Basic realm=\"r" + parameters.length() + "\"" + parameters;
            log.setLength(0);
            get("http://127.0.0.1:" + serve() + "/", Proxy.NO_PROXY);
            System.out.println("credentials for [" + parameters + "]:" + log);
        }
        System.exit(0);
    }
}
