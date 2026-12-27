import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;

/**
 * An {@code https} address builds, and every way of asking for one fails with an
 * {@code IOException} that says so: {@code send}, {@code sendAsync}, through a proxy and after a
 * redirect.
 */
public class HttpClientHttps {
    static void redirect(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int c = in.read();
                if (c < 0) {
                    return;
                }
                head.append((char) c);
            }
            out.write("HTTP/1.1 302 F\r\nContent-Length: 0\r\nLocation: https://localhost/\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException ended) {
            return;
        }
    }

    static void ask(String label, HttpClient client, String address) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address)).build();
        try {
            client.send(request, BodyHandlers.ofString());
            System.out.println(label + ": answered");
        } catch (IOException thrown) {
            System.out.println(label + ": send: " + thrown.getClass().getSimpleName() + ": "
                    + thrown.getMessage());
        }
        try {
            client.sendAsync(request, BodyHandlers.ofString()).get();
            System.out.println(label + ": answered");
        } catch (ExecutionException thrown) {
            System.out.println(label + ": sendAsync: "
                    + thrown.getCause().getClass().getSimpleName() + ": "
                    + thrown.getCause().getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket listening = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
                HttpClient client = HttpClient.newBuilder()
                        .followRedirects(HttpClient.Redirect.NORMAL).build()) {
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try {
                        Socket socket = listening.accept();
                        Thread.ofVirtual().start(() -> redirect(socket));
                    } catch (IOException closed) {
                        return;
                    }
                }
            });
            ask("direct", client, "https://localhost/");
            ask("capitals", client, "HTTPS://localhost:8443/a?b=c");
            ask("redirected", client, "http://127.0.0.1:" + listening.getLocalPort() + "/");
        }
        System.setProperty("http.proxyHost", "proxy.invalid");
        try (HttpClient client = HttpClient.newHttpClient()) {
            ask("behind a proxy", client, "https://example.invalid/");
        }
    }
}
