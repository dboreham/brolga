import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * Which context each spelling of a path reaches, and so whether the authenticator of
 * {@code /auth} and {@code /a/b} stands before it. Several reach {@code /} past them, as on the
 * JVM.
 */
public class HttpServerPaths {
    static final String[] TARGETS = {
        "http://", "//auth", "///auth", "//a/b", "http://h//auth", "HTTP://h/auth",
        "ftp://h/auth", "x:/auth", "http://[::1]/auth", "http://h/%2fauth", "/%2fauth", "/%2Fauth",
        "/%2f", "/a%2fb", "/a%2Fb", "/a//b", "/a/b", "/./auth", "/x/../auth", "/auth/.",
        "/%2e/auth", "/x/%2e%2e/auth", "/auth", "/auth/", "/AUTH", "/auth2", "/auth;x", "/%61uth",
        "/auth%00", "/\\auth", "/auth?x=//", "/t", "/t/", "/%C3%A9", "/%ff",
    };

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpHandler handler = e -> {
            var uri = e.getRequestURI();
            byte[] body = (e.getHttpContext().getPath() + " path=" + uri.getPath() + " raw="
                    + uri.getRawPath()).getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200, body.length);
            e.getResponseBody().write(body);
            e.close();
        };
        server.createContext("/", handler);
        server.createContext("/t/", handler);
        for (String guarded : new String[] {"/auth", "/a/b"}) {
            server.createContext(guarded, handler).setAuthenticator(new Authenticator() {
                @Override
                public Result authenticate(HttpExchange exchange) {
                    return new Failure(401);
                }
            });
        }
        server.start();
        for (String target : TARGETS) {
            try (Socket socket = new Socket("127.0.0.1", server.getAddress().getPort())) {
                socket.setSoTimeout(20_000);
                socket.getOutputStream().write(("GET " + target
                        + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
                String answer = new String(socket.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
                System.out.println(target + " -> " + (answer.isEmpty() ? "nothing"
                        : answer.substring(9, 12) + " "
                                + answer.substring(answer.indexOf("\r\n\r\n") + 4)));
            }
        }
        server.stop(0);
    }
}
